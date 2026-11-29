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
import net.codestory.http.cache.store.CacheStore;

/** Named cache facade. Null keys and values are not supported; null from get means miss. */
public final class Cache<V> {
  private final String name;
  private final CacheStore<V> store;
  private final CacheStatistics statistics;

  /** Creates a cache over a thread-safe store. */
  public Cache(String name, CacheStore<V> store) {
    this.name = Objects.requireNonNull(name, "name");
    this.store = Objects.requireNonNull(store, "store");
    this.statistics = new CacheStatistics(store::size);
  }
  /** Returns the name. */
  public String getName() { return name; }
  /** Returns a value or null and records the lookup. */
  public V get(Object key) {
    V value = store.get(key);
    if (value == null) statistics.miss(); else statistics.hit();
    return value;
  }
  /** Stores a value. */
  public void put(Object key, V value) { store.put(key, value); }
  /** Removes a key. */
  public void evict(Object key) { store.evict(key); }
  /** Removes all entries without resetting the lookup counters. */
  public void clear() { store.clear(); }
  /** Returns the live statistics for this cache. */
  public CacheStatistics getStatistics() { return statistics; }
}
