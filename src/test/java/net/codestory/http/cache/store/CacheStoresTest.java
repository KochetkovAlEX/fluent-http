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

import java.nio.file.*;
import java.net.ServerSocket;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import net.codestory.http.cache.*;
import net.codestory.http.cache.key.SimpleKeyGenerator;
import net.codestory.http.cache.serializer.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.exceptions.JedisConnectionException;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class CacheStoresTest {
  @Rule public TemporaryFolder temporary = new TemporaryFolder();

  private CacheConfiguration config(int maximum, Duration ttl) {
    return CacheConfiguration.builder().maxSize(maximum).ttl(ttl).build();
  }
  private VersionedCacheCodec codec(String version) {
    return new VersionedCacheCodec(version, new JavaCacheSerializer(), new GzipCacheCompressor(), 65536);
  }
  private static final class MutableClock extends Clock {
    private final AtomicLong millis = new AtomicLong(1000);
    @Override public ZoneId getZone() { return ZoneOffset.UTC; }
    @Override public Clock withZone(ZoneId zone) { return this; }
    @Override public Instant instant() { return Instant.ofEpochMilli(millis.get()); }
  }

  @Test public void caffeine_ttl_eviction_async_and_nulls() {
    AtomicLong nanos = new AtomicLong();
    CaffeineCacheStore<String> store = new CaffeineCacheStore<>(config(2, Duration.ofNanos(10)), nanos::get, Runnable::run);
    store.put("a", "A");
    assertEquals("A", store.getAsync("a").join());
    nanos.set(10);
    assertNull(store.get("a"));
    assertEquals(0, store.size());
    store.putAsync("b", "B").join();
    store.put("c", "C");
    store.put("d", "D");
    assertTrue(store.size() <= 2);
    store.evictAsync("b").join();
    store.clearAsync().join();
    assertEquals(0, store.size());
    assertThrows(NullPointerException.class, () -> store.put(null, "value"));
    assertThrows(NullPointerException.class, () -> store.put("key", null));
  }

  private DiskCacheStore<String> disk(Path root, String name, MutableClock clock, CacheConfiguration configuration, String version) {
    return new DiskCacheStore<>(root, name, configuration, new JavaCacheSerializer(), codec(version), String.class, 65536, clock, Runnable::run);
  }

  @Test public void disk_persists_ttl_lru_and_versioned_entries_across_instances() {
    Path root = temporary.getRoot().toPath();
    MutableClock clock = new MutableClock();
    CacheConfiguration configuration = config(2, Duration.ofMillis(20));
    DiskCacheStore<String> first = disk(root, "products", clock, configuration, "1");
    first.put("a", "A");
    clock.millis.addAndGet(2);
    first.put("b", "B");
    clock.millis.addAndGet(2);
    assertEquals("A", first.get("a"));
    clock.millis.addAndGet(2);
    first.put("c", "C");
    assertNull(first.get("b"));
    DiskCacheStore<String> reopened = disk(root, "products", clock, configuration, "1");
    assertEquals("A", reopened.get("a"));
    assertEquals("C", reopened.get("c"));
    DiskCacheStore<String> other = disk(root, "other", clock, configuration, "1");
    other.put("a", "other");
    assertEquals("other", other.get("a"));
    assertNull(disk(root, "products", clock, configuration, "2").get("a"));
    clock.millis.addAndGet(30);
    assertEquals(0, reopened.size());
    assertEquals(0, other.size());
  }

  @Test public void disk_clear_only_removes_cache_records_and_async_is_usable() throws Exception {
    Path root = temporary.getRoot().toPath();
    MutableClock clock = new MutableClock();
    DiskCacheStore<String> store = disk(root, "name", clock, config(3, Duration.ZERO), "1");
    store.putAsync("a", "A").join();
    assertEquals("A", store.getAsync("a").join());
    store.evictAsync("a").join();
    assertNull(store.get("a"));
    store.put("b", "B");
    store.clearAsync().join();
    assertEquals(0, store.size());
    assertThrows(NullPointerException.class, () -> store.put("a", null));
    assertThrows(NullPointerException.class, () -> store.get(null));
    DiskCacheStore<String> small = new DiskCacheStore<>(root, "small", config(1, Duration.ZERO),
        new JavaCacheSerializer(), codec("1"), String.class, 16, clock, Runnable::run);
    assertThrows(IllegalArgumentException.class, () -> small.put("key", "value"));
  }

  @Test public void stores_work_with_manager_and_parallel_access() throws Exception {
    Path root = temporary.getRoot().toPath();
    List<CacheStore<String>> stores = Arrays.asList(
        new CaffeineCacheStore<>(config(1000, Duration.ZERO)),
        disk(root, "parallel", new MutableClock(), config(1000, Duration.ZERO), "1"));
    for (CacheStore<String> store : stores) {
      CacheManager manager = new CacheManager();
      Cache<String> cache = manager.createCache("test", store);
      assertSame(cache, manager.<String>getCache("test"));
      ExecutorService executor = Executors.newFixedThreadPool(6);
      CountDownLatch start = new CountDownLatch(1);
      List<Future<?>> jobs = new ArrayList<>();
      try {
        for (int t = 0; t < 6; t++) {
          final int id = t;
          jobs.add(executor.submit(() -> {
            start.await();
            for (int i = 0; i < 50; i++) {
              String key = id + "-" + i;
              cache.put(key, key);
              assertEquals(key, cache.get(key));
            }
            return null;
          }));
        }
        start.countDown();
        for (Future<?> job : jobs) job.get(30, TimeUnit.SECONDS);
        assertEquals(300, cache.getStatistics().getSize());
      } finally { executor.shutdownNow(); }
    }
  }

  @Test public void redis_failure_is_a_miss_and_mutations_do_not_throw() {
    JedisPool pool = mock(JedisPool.class);
    when(pool.getResource()).thenThrow(new JedisConnectionException("unavailable"));
    RedisCacheStore<String> store = new RedisCacheStore<>(pool, "offline", Duration.ofSeconds(1),
        new JavaCacheSerializer(), codec("1"), String.class, Runnable::run);
    assertNull(store.get("a"));
    store.put("a", "A");
    store.evict("a");
    store.clear();
    assertEquals(0, store.size());
    assertNull(store.getAsync("a").join());
  }

  @Test public void redis_connection_refusal_is_a_cache_miss() throws Exception {
    int port;
    try (ServerSocket socket = new ServerSocket(0)) { port = socket.getLocalPort(); }
    try (JedisPool pool = new JedisPool("127.0.0.1", port)) {
      RedisCacheStore<String> store = new RedisCacheStore<>(pool, "refused", Duration.ofSeconds(1),
          new JavaCacheSerializer(), codec("1"), String.class, Runnable::run);
      assertNull(store.get("a"));
      store.put("a", "A");
      store.evict("a");
      store.clear();
      assertEquals(0, store.size());
    }
  }

  @Test public void disk_supports_simple_keys_and_defends_against_traversal() throws Exception {
    Path root = temporary.getRoot().toPath();
    DiskCacheStore<String> store = disk(root, "../../namespace", new MutableClock(), config(4, Duration.ZERO), "1");
    SimpleKeyGenerator generator = new SimpleKeyGenerator();
    java.lang.reflect.Method method = getClass().getMethod("disk_supports_simple_keys_and_defends_against_traversal");
    Object key = generator.generate(method, "../../key", 42);
    store.put(key, "value");
    assertEquals("value", store.get(generator.generate(method, "../../key", 42)));
    try (java.util.stream.Stream<Path> files = Files.list(root)) {
      assertEquals(1, files.count());
    }
  }

  @Test public void redis_round_trip_invalidation_expiry_and_recovery() throws Exception {
    String host = System.getenv("FLUENT_HTTP_REDIS_HOST");
    if (host == null) {
      System.err.println("Redis integration test skipped: set FLUENT_HTTP_REDIS_HOST and FLUENT_HTTP_REDIS_PORT.");
      Assume.assumeTrue(false);
    }
    int port = Integer.parseInt(System.getenv().getOrDefault("FLUENT_HTTP_REDIS_PORT", "6379"));
    try (JedisPool pool = new JedisPool(host, port)) {
      String namespace = "test-" + UUID.randomUUID();
      RedisCacheStore<String> first = new RedisCacheStore<>(pool, namespace, Duration.ofMillis(600),
          new JavaCacheSerializer(), codec("1"), String.class);
      RedisCacheStore<String> second = new RedisCacheStore<>(pool, namespace, Duration.ofMillis(600),
          new JavaCacheSerializer(), codec("1"), String.class);
      RedisCacheStore<String> isolated = new RedisCacheStore<>(pool, namespace + "-other", Duration.ofSeconds(10),
          new JavaCacheSerializer(), codec("1"), String.class);
      first.putAsync("a", "A").join();
      assertEquals("A", second.getAsync("a").join());
      assertEquals(1, first.size());
      isolated.put("a", "other");
      second.clear();
      assertNull(first.get("a"));
      assertEquals("other", isolated.get("a"));
      first.put("b", "B");
      second.evict("b");
      assertNull(first.get("b"));
      ExecutorService executor = Executors.newFixedThreadPool(4);
      CountDownLatch start = new CountDownLatch(1);
      List<Future<?>> jobs = new ArrayList<>();
      try {
        for (int i = 0; i < 4; i++) {
          final int thread = i;
          jobs.add(executor.submit(() -> {
            start.await();
            for (int j = 0; j < 20; j++) {
              String key = thread + ":" + j;
              first.put(key, key);
              assertEquals(key, second.get(key));
            }
            return null;
          }));
        }
        start.countDown();
        for (Future<?> job : jobs) job.get(20, TimeUnit.SECONDS);
      } finally { executor.shutdownNow(); }
      first.put("expires", "value");
      long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
      while (first.get("expires") != null && System.nanoTime() < deadline) Thread.sleep(20);
      assertNull(first.get("expires"));

      JedisPool unreliable = mock(JedisPool.class);
      when(unreliable.getResource()).thenThrow(new JedisConnectionException("offline")).thenAnswer(invocation -> pool.getResource());
      RedisCacheStore<String> recovering = new RedisCacheStore<>(unreliable, namespace, Duration.ofSeconds(5),
          new JavaCacheSerializer(), codec("1"), String.class);
      first.put("old", "old");
      recovering.evict("old");
      assertNull(recovering.get("old"));
      assertNull(first.get("old"));
      isolated.clear();
      first.clear();
    }
  }
}

