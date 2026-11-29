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

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.function.LongSupplier;

import net.codestory.http.cache.AsyncCacheStore;
import net.codestory.http.cache.CacheConfiguration;

/** Bounded, thread-safe LRU store with expiration measured using a monotonic clock. */
public final class InMemoryCacheStore<V> implements CacheStore<V>, AsyncCacheStore<V> {
  private final LinkedHashMap<Object, Entry<V>> entries = new LinkedHashMap<>(16, 0.75f, true);
  private final long ttlNanos;
  private final int maxSize;
  private final LongSupplier ticker;
  private final Executor executor;

  /** Creates a store using the common pool for asynchronous operations. */
  public InMemoryCacheStore(CacheConfiguration configuration) {
    this(configuration, System::nanoTime, ForkJoinPool.commonPool());
  }

  /** Creates a store using the supplied monotonic nanosecond ticker and executor. */
  public InMemoryCacheStore(CacheConfiguration configuration, LongSupplier ticker, Executor executor) {
    Objects.requireNonNull(configuration, "configuration");
    this.ttlNanos = configuration.getTtl().toNanos();
    this.maxSize = configuration.getMaxSize();
    this.ticker = Objects.requireNonNull(ticker, "ticker");
    this.executor = Objects.requireNonNull(executor, "executor");
  }

  // Access-order reads mutate LinkedHashMap, so every map and expiration operation shares one lock.
  @Override public synchronized V get(Object key) {
    Objects.requireNonNull(key, "key");
    Entry<V> entry = entries.get(key);
    if (entry == null) return null;
    if (expired(entry, ticker.getAsLong())) {
      entries.remove(key);
      return null;
    }
    return entry.value;
  }

  @Override public synchronized void put(Object key, V value) {
    Objects.requireNonNull(key, "key");
    Objects.requireNonNull(value, "value");
    long now = ticker.getAsLong();
    removeExpired(now);
    entries.put(key, new Entry<>(value, now));
    if (entries.size() > maxSize) entries.remove(entries.keySet().iterator().next());
  }

  @Override public synchronized void evict(Object key) { entries.remove(Objects.requireNonNull(key, "key")); }
  @Override public synchronized void clear() { entries.clear(); }
  @Override public synchronized long size() { removeExpired(ticker.getAsLong()); return entries.size(); }

  private boolean expired(Entry<V> entry, long now) { return ttlNanos != 0 && now - entry.createdAt >= ttlNanos; }

  private void removeExpired(long now) {
    if (ttlNanos == 0) return;
    Iterator<Map.Entry<Object, Entry<V>>> iterator = entries.entrySet().iterator();
    while (iterator.hasNext()) if (expired(iterator.next().getValue(), now)) iterator.remove();
  }

  @Override public CompletableFuture<V> getAsync(Object key) { return CompletableFuture.supplyAsync(() -> get(key), executor); }
  @Override public CompletableFuture<Void> putAsync(Object key, V value) { return CompletableFuture.runAsync(() -> put(key, value), executor); }
  @Override public CompletableFuture<Void> evictAsync(Object key) { return CompletableFuture.runAsync(() -> evict(key), executor); }
  @Override public CompletableFuture<Void> clearAsync() { return CompletableFuture.runAsync(this::clear, executor); }

  private static final class Entry<V> {
    private final V value;
    private final long createdAt;
    private Entry(V value, long createdAt) { this.value = value; this.createdAt = createdAt; }
  }
}
