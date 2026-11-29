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

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import net.codestory.http.cache.serializer.CacheSerializer;
import net.codestory.http.cache.serializer.VersionedCacheCodec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import redis.clients.jedis.Jedis;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.params.ScanParams;
import redis.clients.jedis.params.SetParams;
import redis.clients.jedis.resps.ScanResult;
import redis.clients.jedis.exceptions.JedisException;

/**
 * Redis-backed cache shared by processes using a standalone Redis server.
 * Key serializer bytes must be stable for equal keys. TTL is mandatory so old generations expire.
 * Capacity is managed by Redis, not per cache. Pool ownership remains with the caller.
 * During network partitions other clients can still observe stale data until invalidation succeeds.
 */
public final class RedisCacheStore<V> extends AbstractAsyncCacheStore<V> {
  private static final Logger LOG = LoggerFactory.getLogger(RedisCacheStore.class);
  private final JedisPool pool;
  private final String prefix;
  private final String generationKey;
  private final CacheSerializer keySerializer;
  private final VersionedCacheCodec codec;
  private final Class<V> valueType;
  private final long ttlMillis;
  private boolean invalidationPending;

  /** Creates a Redis store; the provided pool should use finite connection and read timeouts. */
  public RedisCacheStore(JedisPool pool, String namespace, Duration ttl, CacheSerializer keySerializer,
                         VersionedCacheCodec codec, Class<V> valueType) {
    this(pool, namespace, ttl, keySerializer, codec, valueType, ForkJoinPool.commonPool());
  }

  /** Creates a Redis store with an explicit asynchronous executor. */
  public RedisCacheStore(JedisPool pool, String namespace, Duration ttl, CacheSerializer keySerializer,
                         VersionedCacheCodec codec, Class<V> valueType, Executor executor) {
    super(executor);
    this.pool = Objects.requireNonNull(pool, "pool");
    this.prefix = "fluent-http:cache:" + StoreKeys.hashName(namespace) + ":";
    this.generationKey = prefix + "generation";
    this.keySerializer = Objects.requireNonNull(keySerializer, "keySerializer");
    this.codec = Objects.requireNonNull(codec, "codec");
    this.valueType = Objects.requireNonNull(valueType, "valueType");
    Objects.requireNonNull(ttl, "ttl");
    if (ttl.isZero() || ttl.isNegative()) throw new IllegalArgumentException("Redis TTL must be positive");
    try { this.ttlMillis = Math.max(1, ttl.toMillis()); }
    catch (ArithmeticException e) { throw new IllegalArgumentException("TTL too large", e); }
  }

  // Serializing operations per instance prevents a recovery read racing pending invalidation.
  private String generation(Jedis jedis) {
    if (invalidationPending) {
      jedis.incr(generationKey);
      invalidationPending = false;
    }
    String generation = jedis.get(generationKey);
    return generation == null ? "0" : generation;
  }

  private String entryPrefix(String generation) { return prefix + "entry:" + generation + ":"; }
  private byte[] key(String generation, String digest) {
    return (entryPrefix(generation) + digest).getBytes(StandardCharsets.UTF_8);
  }

  @Override public synchronized V get(Object key) {
    String digest = StoreKeys.hashKey(keySerializer, key);
    try (Jedis jedis = pool.getResource()) {
      byte[] data = jedis.get(key(generation(jedis), digest));
      if (data == null) return null;
      try { return codec.decode(data, valueType).orElse(null); }
      catch (RuntimeException e) { LOG.warn("Invalid Redis cache entry; treating as a miss", e); return null; }
    } catch (JedisException e) {
      LOG.warn("Redis cache read failed; treating as a miss", e);
      return null;
    }
  }

  @Override public synchronized void put(Object key, V value) {
    String digest = StoreKeys.hashKey(keySerializer, key);
    byte[] data = codec.encode(Objects.requireNonNull(value, "value"));
    try (Jedis jedis = pool.getResource()) {
      jedis.set(key(generation(jedis), digest), data, SetParams.setParams().px(ttlMillis));
    } catch (JedisException e) {
      invalidationPending = true;
      LOG.warn("Redis cache write failed; cache will be invalidated on recovery", e);
    }
  }

  @Override public synchronized void evict(Object key) {
    String digest = StoreKeys.hashKey(keySerializer, key);
    try (Jedis jedis = pool.getResource()) {
      jedis.del(key(generation(jedis), digest));
    } catch (JedisException e) {
      invalidationPending = true;
      LOG.warn("Redis cache eviction failed; cache will be invalidated on recovery", e);
    }
  }

  @Override public synchronized void clear() {
    try (Jedis jedis = pool.getResource()) {
      generation(jedis);
      jedis.incr(generationKey);
    } catch (JedisException e) {
      invalidationPending = true;
      LOG.warn("Redis cache clear failed; cache will be invalidated on recovery", e);
    }
  }

  /** Returns a best-effort count of entries in the active generation. */
  @Override public synchronized long size() {
    try (Jedis jedis = pool.getResource()) {
      String pattern = entryPrefix(generation(jedis)) + "*";
      String cursor = ScanParams.SCAN_POINTER_START;
      long count = 0;
      do {
        ScanResult<String> result = jedis.scan(cursor, new ScanParams().match(pattern).count(256));
        List<String> keys = result.getResult();
        count += keys.size();
        cursor = result.getCursor();
      } while (!ScanParams.SCAN_POINTER_START.equals(cursor));
      return count;
    } catch (JedisException e) {
      LOG.warn("Redis cache size unavailable", e);
      return 0;
    }
  }
}

