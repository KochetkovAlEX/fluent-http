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

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.prometheusmetrics.PrometheusConfig;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import java.lang.management.ManagementFactory;
import java.util.concurrent.*;
import java.util.*;
import javax.management.*;
import net.codestory.http.cache.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class CacheMonitoringTest {
  @Test public void prometheus_registry_exports_cache_metrics() {
    CacheManager manager = new CacheManager();
    Cache<String> cache = manager.getCache("products");
    cache.put("a", "A");
    cache.get("a");
    cache.get("missing");
    PrometheusMeterRegistry registry = new PrometheusMeterRegistry(PrometheusConfig.DEFAULT);
    MicrometerCacheMetrics metrics = new MicrometerCacheMetrics(manager, "prometheus-test");
    try {
      metrics.bindTo(registry);
      String output = registry.scrape();
      assertTrue(output.contains("fluent_cache_requests_total"));
      assertTrue(output.contains("fluent_cache_size"));
      assertTrue(output.contains("cache=\"products\""));
      assertTrue(output.contains("result=\"hit\""));
      assertTrue(output.contains("result=\"miss\""));
    } finally {
      metrics.close();
      registry.close();
    }
  }

  @Test public void jmx_registers_reads_current_values_and_unregisters() throws Exception {
    CacheManager manager = new CacheManager();
    Cache<String> cache = manager.getCache("products");
    cache.put("a", "A");
    cache.get("a");
    cache.get("missing");
    MBeanServer server = MBeanServerFactory.createMBeanServer();
    CacheJmxRegistration registration = new CacheJmxRegistration(server, manager, "test,name");
    ObjectName name = registration.getObjectName();
    assertTrue(server.isRegistered(name));
    assertArrayEquals(new String[]{"products"}, (String[]) server.getAttribute(name, "CacheNames"));
    assertEquals(1L, server.invoke(name, "hits", new Object[]{"products"}, new String[]{"java.lang.String"}));
    assertEquals(1L, server.invoke(name, "misses", new Object[]{"products"}, new String[]{"java.lang.String"}));
    assertEquals(1L, server.invoke(name, "size", new Object[]{"products"}, new String[]{"java.lang.String"}));
    assertEquals(0.5, (Double) server.invoke(name, "hitRate", new Object[]{"products"}, new String[]{"java.lang.String"}), 0.0);
    assertThrows(InstanceAlreadyExistsException.class, () -> new CacheJmxRegistration(server, manager, "test,name"));
    registration.close();
    registration.close();
    assertFalse(server.isRegistered(name));
    assertThrows(IllegalArgumentException.class, () -> new CacheMonitor(manager).size("absent"));
    assertThrows(IllegalArgumentException.class, () -> new CacheJmxRegistration(server, manager, " "));
    assertNotNull(ManagementFactory.getPlatformMBeanServer());
  }

  @Test public void metrics_refresh_counts_hits_misses_and_release_only_own_meters() {
    CacheManager manager = new CacheManager();
    Cache<String> cache = manager.getCache("products");
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    MicrometerCacheMetrics adapter = new MicrometerCacheMetrics(manager, "manager-one");
    MicrometerCacheMetrics other = new MicrometerCacheMetrics(manager, "manager-two");
    assertThrows(IllegalStateException.class, adapter::refresh);
    adapter.bindTo(registry);
    adapter.bindTo(registry);
    other.bindTo(registry);
    MicrometerCacheMetrics duplicate = new MicrometerCacheMetrics(manager, "manager-one");
    assertThrows(IllegalStateException.class, () -> duplicate.bindTo(registry));
    duplicate.close();
    assertNotNull(registry.find("fluent.cache.size").tags("manager", "manager-one", "cache", "products").gauge());
    cache.put("a", "A");
    cache.get("a");
    cache.get("missing");
    assertEquals(1.0, registry.get("fluent.cache.requests").tags("manager", "manager-one", "cache", "products", "result", "hit").functionCounter().count(), 0.0);
    assertEquals(1.0, registry.get("fluent.cache.requests").tags("manager", "manager-one", "cache", "products", "result", "miss").functionCounter().count(), 0.0);
    assertEquals(1.0, registry.get("fluent.cache.size").tags("manager", "manager-one", "cache", "products").gauge().value(), 0.0);
    manager.getCache("new");
    adapter.refresh();
    assertEquals(0.0, registry.get("fluent.cache.size").tags("manager", "manager-one", "cache", "new").gauge().value(), 0.0);
    SimpleMeterRegistry another = new SimpleMeterRegistry();
    assertThrows(IllegalStateException.class, () -> adapter.bindTo(another));
    adapter.close();
    adapter.close();
    assertNull(registry.find("fluent.cache.size").tags("manager", "manager-one", "cache", "products").gauge());
    assertNotNull(registry.find("fluent.cache.size").tags("manager", "manager-two", "cache", "products").gauge());
    assertThrows(IllegalStateException.class, adapter::refresh);
    assertThrows(IllegalStateException.class, () -> adapter.bindTo(registry));
    other.close();
    another.close();
    registry.close();
  }

  @Test public void counters_remain_correct_during_concurrent_requests_and_refresh() throws Exception {
    CacheManager manager = new CacheManager();
    Cache<String> cache = manager.getCache("shared");
    cache.put("a", "A");
    SimpleMeterRegistry registry = new SimpleMeterRegistry();
    MicrometerCacheMetrics adapter = new MicrometerCacheMetrics(manager, "concurrency");
    adapter.bindTo(registry);
    ExecutorService pool = Executors.newFixedThreadPool(6);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<?>> tasks = new ArrayList<>();
    try {
      for (int t = 0; t < 5; t++) tasks.add(pool.submit(() -> {
        start.await();
        for (int i = 0; i < 1000; i++) { cache.get("a"); cache.get("missing"); }
        return null;
      }));
      tasks.add(pool.submit(() -> {
        start.await();
        for (int i = 0; i < 100; i++) adapter.refresh();
        return null;
      }));
      start.countDown();
      for (Future<?> task : tasks) task.get(20, TimeUnit.SECONDS);
      assertEquals(5000, cache.getStatistics().getHitCount());
      assertEquals(5000, cache.getStatistics().getMissCount());
      assertEquals(5000, registry.get("fluent.cache.requests").tags("cache", "shared", "result", "hit").functionCounter().count(), 0.0);
    } finally {
      pool.shutdownNow();
      adapter.close();
      registry.close();
    }
  }
}

