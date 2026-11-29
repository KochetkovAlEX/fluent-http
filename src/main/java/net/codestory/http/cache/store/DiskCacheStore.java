/**
 * Copyright (C) 2013-2015 all@code-story.net
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License
 */
package net.codestory.http.cache.store;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.codestory.http.cache.CacheConfiguration;
import net.codestory.http.cache.serializer.CacheSerializer;
import net.codestory.http.cache.serializer.VersionedCacheCodec;

/**
 * File-backed cache using atomic replacement and bounded LRU eviction.
 * Instances sharing a directory are synchronized within one JVM, not across processes.
 * The key serializer must produce stable bytes for equal keys across restarts.
 */
public final class DiskCacheStore<V> extends AbstractAsyncCacheStore<V> {
  private static final ConcurrentMap<Path, Object> LOCKS = new ConcurrentHashMap<>();
  private final Path directory;
  private final Object lock;
  private final CacheSerializer keySerializer;
  private final VersionedCacheCodec codec;
  private final Class<V> valueType;
  private final long ttlMillis;
  private final int maxSize;
  private final int maxRecordBytes;
  private final Clock clock;

  /** Creates a disk store under a hashed namespace, with a 16 MiB per-record limit. */
  public DiskCacheStore(Path root, String namespace, CacheConfiguration config, CacheSerializer keySerializer,
                        VersionedCacheCodec codec, Class<V> valueType) {
    this(root, namespace, config, keySerializer, codec, valueType, 16 * 1024 * 1024, Clock.systemUTC(), ForkJoinPool.commonPool());
  }

  /** Creates a store with explicit record limit, clock, and executor. */
  public DiskCacheStore(Path root, String namespace, CacheConfiguration config, CacheSerializer keySerializer,
                        VersionedCacheCodec codec, Class<V> valueType, int maxRecordBytes, Clock clock, Executor executor) {
    super(executor);
    Objects.requireNonNull(config, "config");
    this.directory = Objects.requireNonNull(root, "root").toAbsolutePath().normalize().resolve(StoreKeys.hashName(namespace));
    this.lock = LOCKS.computeIfAbsent(directory, ignored -> new Object());
    this.keySerializer = Objects.requireNonNull(keySerializer, "keySerializer");
    this.codec = Objects.requireNonNull(codec, "codec");
    this.valueType = Objects.requireNonNull(valueType, "valueType");
    if (maxRecordBytes <= 8) throw new IllegalArgumentException("maxRecordBytes must exceed 8");
    this.maxRecordBytes = maxRecordBytes;
    this.clock = Objects.requireNonNull(clock, "clock");
    this.ttlMillis = config.getTtl().isZero() ? 0 : Math.max(1, config.getTtl().toMillis());
    this.maxSize = config.getMaxSize();
    try { Files.createDirectories(directory); }
    catch (IOException e) { throw new CacheStorageException("Unable to create cache directory", e); }
  }

  private Path path(Object key) { return directory.resolve(StoreKeys.hashKey(keySerializer, key) + ".cache"); }

  @Override public V get(Object key) {
    Path path = path(key);
    synchronized (lock) {
      try {
        if (!Files.exists(path)) return null;
        long size = Files.size(path);
        if (size < 8 || size > maxRecordBytes) throw new IOException("Invalid cache record size");
        try (DataInputStream in = new DataInputStream(Files.newInputStream(path))) {
          long expires = in.readLong();
          if (expires != 0 && clock.millis() >= expires) { Files.deleteIfExists(path); return null; }
          byte[] value = new byte[(int) size - 8];
          in.readFully(value);
          Optional<V> result = codec.decode(value, valueType);
          if (!result.isPresent()) { Files.deleteIfExists(path); return null; }
          Files.setLastModifiedTime(path, FileTime.fromMillis(clock.millis()));
          return result.get();
        }
      } catch (IOException e) { throw new CacheStorageException("Unable to read cache record", e); }
    }
  }

  @Override public void put(Object key, V value) {
    Path path = path(key);
    byte[] bytes = codec.encode(Objects.requireNonNull(value, "value"));
    if (bytes.length > maxRecordBytes - 8) throw new IllegalArgumentException("Cache record exceeds limit");
    synchronized (lock) {
      Path temporary = null;
      try {
        temporary = Files.createTempFile(directory, "cache-", ".tmp");
        long now = clock.millis();
        long expires = ttlMillis == 0 ? 0 : (now > Long.MAX_VALUE - ttlMillis ? Long.MAX_VALUE : now + ttlMillis);
        try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(temporary))) {
          out.writeLong(expires);
          out.write(bytes);
        }
        try { Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException e) { Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING); }
        temporary = null;
        Files.setLastModifiedTime(path, FileTime.fromMillis(now));
        trim();
      } catch (IOException e) { throw new CacheStorageException("Unable to write cache record", e); }
      finally {
        if (temporary != null) {
          try { Files.deleteIfExists(temporary); } catch (IOException ignored) { /* best effort */ }
        }
      }
    }
  }

  @Override public void evict(Object key) {
    Path path = path(key);
    synchronized (lock) {
      try { Files.deleteIfExists(path); }
      catch (IOException e) { throw new CacheStorageException("Unable to evict cache record", e); }
    }
  }

  @Override public void clear() {
    synchronized (lock) {
      try { for (Path path : records()) Files.deleteIfExists(path); }
      catch (IOException e) { throw new CacheStorageException("Unable to clear cache", e); }
    }
  }

  @Override public long size() {
    synchronized (lock) {
      try { return liveRecords().size(); }
      catch (IOException e) { throw new CacheStorageException("Unable to count cache records", e); }
    }
  }

  private List<Path> records() throws IOException {
    try (Stream<Path> stream = Files.list(directory)) {
      return stream.filter(p -> p.getFileName().toString().matches("[0-9a-f]{64}\\.cache")).collect(Collectors.toList());
    }
  }

  private List<Path> liveRecords() throws IOException {
    List<Path> paths = records();
    Iterator<Path> iterator = paths.iterator();
    while (iterator.hasNext()) {
      Path path = iterator.next();
      try (DataInputStream in = new DataInputStream(Files.newInputStream(path))) {
        long expires = in.readLong();
        if (expires != 0 && clock.millis() >= expires) { Files.deleteIfExists(path); iterator.remove(); }
      }
    }
    return paths;
  }

  private void trim() throws IOException {
    List<Path> paths = liveRecords();
    while (paths.size() > maxSize) {
      Path oldest = null;
      FileTime oldestTime = null;
      for (Path path : paths) {
        FileTime time = Files.getLastModifiedTime(path);
        if (oldest == null || time.compareTo(oldestTime) < 0) { oldest = path; oldestTime = time; }
      }
      Files.deleteIfExists(oldest);
      paths.remove(oldest);
    }
  }
}

