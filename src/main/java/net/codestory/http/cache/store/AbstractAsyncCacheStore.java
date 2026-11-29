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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.codestory.http.cache.AsyncCacheStore;

/** Shared asynchronous adapter; executor ownership remains with the caller. */
abstract class AbstractAsyncCacheStore<V> implements CacheStore<V>, AsyncCacheStore<V> {
  private final Executor executor;
  AbstractAsyncCacheStore(Executor executor) { this.executor = Objects.requireNonNull(executor, "executor"); }
  @Override public CompletableFuture<V> getAsync(Object key) { return CompletableFuture.supplyAsync(() -> get(key), executor); }
  @Override public CompletableFuture<Void> putAsync(Object key, V value) { return CompletableFuture.runAsync(() -> put(key, value), executor); }
  @Override public CompletableFuture<Void> evictAsync(Object key) { return CompletableFuture.runAsync(() -> evict(key), executor); }
  @Override public CompletableFuture<Void> clearAsync() { return CompletableFuture.runAsync(this::clear, executor); }
}

