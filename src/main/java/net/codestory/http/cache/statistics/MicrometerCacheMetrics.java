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
package net.codestory.http.cache.statistics;

import java.util.*;
import io.micrometer.core.instrument.*;
import io.micrometer.core.instrument.binder.MeterBinder;
import net.codestory.http.cache.*;

/**
 * Optional Micrometer adapter. Call refresh after new cache names are registered.
 * Close removes only meters registered by this adapter.
 */
public final class MicrometerCacheMetrics implements MeterBinder, AutoCloseable {
  private final CacheManager manager;
  private final String managerTag;
  private final Map<String, List<Meter>> meters = new HashMap<>();
  private MeterRegistry registry;
  private boolean closed;

  /** Creates an adapter with an automatically generated, instance-specific manager tag. */
  public MicrometerCacheMetrics(CacheManager manager) { this(manager, UUID.randomUUID().toString()); }

  /** Creates an adapter with a unique, stable manager tag within a registry. */
  public MicrometerCacheMetrics(CacheManager manager, String managerTag) {
    this.manager = Objects.requireNonNull(manager, "manager");
    this.managerTag = Objects.requireNonNull(managerTag, "managerTag");
    if (managerTag.trim().isEmpty()) throw new IllegalArgumentException("managerTag must not be blank");
  }

  /** Binds the currently known caches to a single registry. */
  @Override public synchronized void bindTo(MeterRegistry registry) {
    Objects.requireNonNull(registry, "registry");
    if (closed) throw new IllegalStateException("Metrics adapter is closed");
    if (this.registry != null && this.registry != registry) throw new IllegalStateException("Already bound to another registry");
    this.registry = registry;
    refresh();
  }

  /** Adds meters for caches created after binding. */
  public synchronized void refresh() {
    if (closed || registry == null) throw new IllegalStateException("Metrics adapter is not active");
    for (String name : manager.getCacheNames()) {
      if (!meters.containsKey(name)) {
        CacheStatistics stats = manager.findCache(name).get().getStatistics();
        List<Meter> registered = new ArrayList<>();
        synchronized (registry) {
          if (registry.find("fluent.cache.requests").tags("cache", name, "manager", managerTag, "result", "hit").meter() != null
              || registry.find("fluent.cache.requests").tags("cache", name, "manager", managerTag, "result", "miss").meter() != null
              || registry.find("fluent.cache.size").tags("cache", name, "manager", managerTag).meter() != null) {
            throw new IllegalStateException("Meters already registered for manager and cache: " + managerTag + "/" + name);
          }
          registered.add(FunctionCounter.builder("fluent.cache.requests", stats, CacheStatistics::getHitCount)
              .tag("cache", name).tag("manager", managerTag).tag("result", "hit").register(registry));
          registered.add(FunctionCounter.builder("fluent.cache.requests", stats, CacheStatistics::getMissCount)
              .tag("cache", name).tag("manager", managerTag).tag("result", "miss").register(registry));
          registered.add(Gauge.builder("fluent.cache.size", stats, value -> value.getSize())
              .tag("cache", name).tag("manager", managerTag).strongReference(true).register(registry));
        }
        meters.put(name, registered);
      }
    }
  }

  /** Removes this adapter's meters without closing the registry. */
  @Override public synchronized void close() {
    if (closed) return;
    if (registry != null) meters.values().forEach(list -> list.forEach(registry::remove));
    meters.clear();
    closed = true;
  }
}

