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

import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.function.LongSupplier;
import com.github.benmanes.caffeine.cache.Caffeine;
import net.codestory.http.cache.CacheConfiguration;

/** Caffeine-backed cache with expire-after-write and bounded approximate eviction. */
public final class CaffeineCacheStore<V> extends AbstractAsyncCacheStore<V> {
  private final com.github.benmanes.caffeine.cache.Cache<Object, V> cache;

  /** Creates a store with the supplied configuration and common async executor. */
  public CaffeineCacheStore(CacheConfiguration config) { this(config, System::nanoTime, ForkJoinPool.commonPool()); }

  /** Creates a store with an injectable monotonic nanosecond ticker and executor. */
  public CaffeineCacheStore(CacheConfiguration config, LongSupplier ticker, Executor executor) {
    super(executor);
    Objects.requireNonNull(config, "config");
    Objects.requireNonNull(ticker, "ticker");
    Caffeine<Object, Object> builder = Caffeine.newBuilder().maximumSize(config.getMaxSize()).ticker(ticker::getAsLong);
    if (!config.getTtl().isZero()) builder.expireAfterWrite(config.getTtl());
    cache = builder.build();
  }

  @Override public V get(Object key) { return cache.getIfPresent(Objects.requireNonNull(key, "key")); }
  @Override public void put(Object key, V value) { cache.put(Objects.requireNonNull(key, "key"), Objects.requireNonNull(value, "value")); }
  @Override public void evict(Object key) { cache.invalidate(Objects.requireNonNull(key, "key")); }
  @Override public void clear() { cache.invalidateAll(); }
  @Override public long size() { cache.cleanUp(); return cache.estimatedSize(); }
}

