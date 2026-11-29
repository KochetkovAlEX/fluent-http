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
package net.codestory.http.cache;

import java.util.Objects;
import java.util.Set;
import java.util.HashSet;
import java.util.Collections;
import java.util.UUID;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;
import net.codestory.http.cache.store.InMemoryCacheStore;
import net.codestory.http.cache.store.CacheStore;

/** Thread-safe registry of named caches. Each name has one value type. */
public final class CacheManager {
  private final CacheConfiguration defaults;
  private final ConcurrentMap<String, Cache<?>> caches = new ConcurrentHashMap<>();
  private final ConcurrentMap<String, Object> operationLocks = new ConcurrentHashMap<>();
  private final ConcurrentMap<String, AtomicLong> mutationVersions = new ConcurrentHashMap<>();
  private final AtomicLong httpGeneration = new AtomicLong();
  private final String httpInstance = UUID.randomUUID().toString();

  /** Creates a manager using the default configuration. */
  public CacheManager() { this(CacheConfiguration.builder().build()); }
  /** Creates a manager with settings used for newly requested names. */
  public CacheManager(CacheConfiguration defaults) { this.defaults = Objects.requireNonNull(defaults, "defaults"); }

  /** Returns the named cache, creating it once if necessary. Use a consistent value type per name. */
  @SuppressWarnings("unchecked")
  public <V> Cache<V> getCache(String name) {
    validateName(name);
    return (Cache<V>) caches.computeIfAbsent(name, key -> new Cache<>(key, new InMemoryCacheStore<>(defaults)));
  }

  /** Registers a specifically configured cache; fails if the name already exists. */
  public <V> Cache<V> createCache(String name, CacheConfiguration configuration) {
    return createCache(name, new InMemoryCacheStore<>(Objects.requireNonNull(configuration, "configuration")));
  }

  /** Registers a cache using a supplied store; the caller retains ownership of its resources. */
  public <V> Cache<V> createCache(String name, CacheStore<V> store) {
    validateName(name);
    Cache<V> cache = new Cache<>(name, Objects.requireNonNull(store, "store"));
    if (caches.putIfAbsent(name, cache) != null) throw new IllegalStateException("Cache already exists: " + name);
    return cache;
  }

  /** Returns a snapshot of registered names. */
  public Set<String> getCacheNames() { return Collections.unmodifiableSet(new HashSet<>(caches.keySet())); }

  /** Finds an existing cache without creating a new one. */
  public Optional<Cache<?>> findCache(String name) {
    validateName(name);
    return Optional.ofNullable(caches.get(name));
  }

  /** Clears an existing named cache and invalidates local HTTP snapshots; returns false if absent. */
  public boolean clearCache(String name) {
    validateName(name);
    Cache<?> cache = caches.get(name);
    if (cache == null) return false;
    synchronized (operationLock(name)) {
      cacheMutated(name);
      cache.clear();
    }
    return true;
  }
  /** Clears every currently registered cache. */
  public void clear() { caches.values().forEach(Cache::clear); }

  /** Returns the lock coordinating annotated operations on a named cache in this JVM. */
  public Object operationLock(String name) {
    validateName(name);
    return operationLocks.computeIfAbsent(name, ignored -> new Object());
  }

  /** Returns the local mutation version for a named cache. */
  public long mutationVersion(String name) {
    validateName(name);
    return mutationVersions.computeIfAbsent(name, ignored -> new AtomicLong()).get();
  }

  /** Advances method and HTTP generations after an annotated cache mutation. */
  public void cacheMutated(String name) {
    validateName(name);
    mutationVersions.computeIfAbsent(name, ignored -> new AtomicLong()).incrementAndGet();
    httpGeneration.incrementAndGet();
  }

  /** Returns the generation used to invalidate local HTTP cache entries. */
  public long httpGeneration() { return httpGeneration.get(); }

  /** Returns an instance-specific HTTP cache version, preventing stale snapshots after restart. */
  public String httpCacheVersion() { return httpInstance + ":" + httpGeneration.get(); }

  private static void validateName(String name) {
    Objects.requireNonNull(name, "name");
    if (name.trim().isEmpty()) throw new IllegalArgumentException("name must not be blank");
  }
}
