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

import net.codestory.http.cache.store.InMemoryCacheStore;
import org.junit.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.*;
import static org.junit.Assert.assertThrows;

public class CacheCoreTest {
  private final AtomicLong time = new AtomicLong();

  private <V> InMemoryCacheStore<V> store(Duration ttl, int size) {
    return new InMemoryCacheStore<>(CacheConfiguration.builder().ttl(ttl).maxSize(size).build(), time::get, Runnable::run);
  }

  @Test public void ttl_expires_at_boundary_and_put_resets_it() {
    InMemoryCacheStore<String> store = store(Duration.ofNanos(10), 2);
    store.put("a", "old");
    time.set(9);
    assertThat(store.get("a")).isEqualTo("old");
    store.put("a", "new");
    time.set(18);
    assertThat(store.get("a")).isEqualTo("new");
    time.set(19);
    assertThat(store.get("a")).isNull();
    assertThat(store.size()).isZero();
  }

  @Test public void lru_access_and_expiration_control_eviction() {
    InMemoryCacheStore<String> store = store(Duration.ofNanos(10), 2);
    store.put("a", "a");
    time.set(5);
    store.put("b", "b");
    assertThat(store.get("a")).isEqualTo("a");
    store.put("c", "c");
    assertThat(store.get("b")).isNull();
    time.set(10);
    store.put("d", "d");
    assertThat(store.get("a")).isNull();
    assertThat(store.get("c")).isEqualTo("c");
    assertThat(store.size()).isEqualTo(2);
  }

  @Test public void no_expiration_null_and_configuration_validation() {
    InMemoryCacheStore<String> store = store(Duration.ZERO, 1);
    store.put("a", "value");
    time.set(Long.MAX_VALUE);
    assertThat(store.get("a")).isEqualTo("value");
    assertThrows(NullPointerException.class, () -> store.put(null, "v"));
    assertThrows(NullPointerException.class, () -> store.put("a", null));
    assertThrows(NullPointerException.class, () -> store.get(null));
    assertThrows(NullPointerException.class, () -> store.evict(null));
    assertThrows(IllegalArgumentException.class, () -> CacheConfiguration.builder().ttl(Duration.ofNanos(-1)));
    assertThrows(IllegalArgumentException.class, () -> CacheConfiguration.builder().ttl(Duration.ofSeconds(Long.MAX_VALUE)));
    assertThrows(IllegalArgumentException.class, () -> CacheConfiguration.builder().maxSize(0));
  }

  @Test public void statistics_and_manager_keep_names_separate() {
    CacheManager manager = new CacheManager(CacheConfiguration.builder().defaultTtl(Duration.ZERO).build());
    Cache<String> first = manager.getCache("first");
    Cache<String> second = manager.createCache("second", CacheConfiguration.builder().maxSize(1).build());
    assertThat(first.getStatistics().getHitRate()).isZero();
    assertThat(first.getStatistics().getMissRate()).isZero();
    first.put("key", "value");
    assertThat(first.get("key")).isEqualTo("value");
    assertThat(first.get("missing")).isNull();
    assertThat(first.getStatistics().getHitCount()).isEqualTo(1);
    assertThat(first.getStatistics().getMissCount()).isEqualTo(1);
    assertThat(first.getStatistics().getHitRate()).isEqualTo(0.5);
    assertThat(first.getStatistics().getMissRate()).isEqualTo(0.5);
    assertThat(first.getStatistics().getSize()).isEqualTo(1);
    assertThat(second.get("key")).isNull();
    assertThat(manager.<String>getCache("first")).isSameAs(first);
    assertThat(manager.getCacheNames()).containsExactlyInAnyOrder("first", "second");
    assertThrows(IllegalStateException.class, () -> manager.createCache("first", CacheConfiguration.builder().build()));
    assertThrows(IllegalArgumentException.class, () -> manager.getCache("  "));
    first.evict("key");
    first.put("a", "a");
    manager.clear();
    assertThat(first.getStatistics().getSize()).isZero();
    assertThat(first.getStatistics().getHitCount()).isEqualTo(1);
  }

  @Test public void async_operations_complete_and_propagate_failures() {
    InMemoryCacheStore<String> store = store(Duration.ZERO, 2);
    store.putAsync("a", "a").join();
    assertThat(store.getAsync("a").join()).isEqualTo("a");
    store.evictAsync("a").join();
    assertThat(store.getAsync("a").join()).isNull();
    store.putAsync("b", "b").join();
    store.clearAsync().join();
    assertThat(store.size()).isZero();
    assertThrows(CompletionException.class, () -> store.putAsync("a", null).join());
  }

  @Test public void concurrent_access_keeps_values_and_statistics_consistent() throws Exception {
    int threads = 8;
    int iterations = 1000;
    CacheManager manager = new CacheManager(CacheConfiguration.builder().ttl(Duration.ZERO).maxSize(threads * iterations).build());
    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<?>> futures = new ArrayList<>();
    try {
      for (int t = 0; t < threads; t++) {
        final int thread = t;
        futures.add(pool.submit(() -> {
          start.await();
          Cache<Integer> cache = manager.getCache("shared");
          for (int i = 0; i < iterations; i++) {
            String key = thread + ":" + i;
            cache.put(key, i);
            if (!Integer.valueOf(i).equals(cache.get(key))) throw new AssertionError(key);
          }
          return null;
        }));
      }
      start.countDown();
      for (Future<?> future : futures) future.get(30, TimeUnit.SECONDS);
      Cache<Integer> cache = manager.getCache("shared");
      assertThat(cache.getStatistics().getSize()).isEqualTo(threads * iterations);
      assertThat(cache.getStatistics().getHitCount()).isEqualTo(threads * iterations);
      assertThat(cache.getStatistics().getMissCount()).isZero();
    } finally {
      pool.shutdownNow();
    }
  }
}
