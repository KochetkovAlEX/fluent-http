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
package net.codestory.http.cache.annotation;

import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import net.codestory.http.cache.*;
import net.codestory.http.cache.store.CacheStore;
import net.codestory.http.payload.Payload;
import org.junit.Test;
import static org.junit.Assert.*;

public class CacheMethodInterceptorTest {
  public static class Methods {
    @Cacheable("values") public String read(@CacheKey String id) { return id; }
    @CachePut("values") public String update(@CacheKey String id, String body) { return body; }
    @CacheEvict("values") public void evict(@CacheKey String id) { }
    @CacheEvict(value="values", allEntries=true) public void clear() { }
    @CacheEvict(value="values", beforeInvocation=true) public void evictBefore(@CacheKey String id) { }
    @Cacheable("values") public CompletableFuture<String> future(@CacheKey String id) { return null; }
    @CachePut("values") public CompletableFuture<String> futureUpdate(@CacheKey String id) { return null; }
    @Cacheable("values") @CacheCondition("#p1 > 0")
    public String conditional(@CacheKey String id, int amount) { return id; }
    @Cacheable("values") public String multiple(@CacheKey int[] a, @CacheKey String b, String ignored) { return b; }
    @Cacheable("values") @CachePut("values") public String invalid() { return ""; }
    public String ordinary() { return ""; }
  }

  private final CacheManager manager = new CacheManager();
  private CacheMethodInterceptor interceptor(String name, Class<?>... args) throws Exception {
    return CacheMethodInterceptor.forMethod(Methods.class.getMethod(name, args), () -> manager);
  }

  @Test public void puts_only_selected_key_and_evicts_on_success() throws Exception {
    Cache<String> cache = manager.getCache("values");
    cache.put("other", "untouched");
    CacheMethodInterceptor read = interceptor("read", String.class);
    AtomicInteger calls = new AtomicInteger();
    assertEquals("old", read.invoke(new Object[]{"a"}, () -> { calls.incrementAndGet(); return "old"; }));
    assertEquals("old", read.invoke(new Object[]{"a"}, () -> { calls.incrementAndGet(); return "unexpected"; }));
    CacheMethodInterceptor put = interceptor("update", String.class, String.class);
    assertEquals("new", put.invoke(new Object[]{"a", "new"}, () -> "new"));
    assertEquals("new", cache.get("a"));
    assertEquals("untouched", cache.get("other"));
    assertEquals(1, calls.get());
    long version = manager.httpGeneration();
    CacheMethodInterceptor evict = interceptor("evict", String.class);
    assertThrows(InvocationTargetException.class, () -> evict.invoke(new Object[]{"a"}, () -> { throw new InvocationTargetException(new IllegalStateException()); }));
    assertEquals("new", cache.get("a"));
    assertEquals(version, manager.httpGeneration());
    evict.invoke(new Object[]{"a"}, () -> null);
    assertNull(cache.get("a"));
    assertEquals("untouched", cache.get("other"));
    interceptor("clear").invoke(new Object[]{}, () -> null);
    assertEquals(0, cache.getStatistics().getSize());
  }

  @Test public void before_invocation_null_error_and_condition_cases() throws Exception {
    Cache<String> cache = manager.getCache("values");
    cache.put("a", "cached");
    assertThrows(InvocationTargetException.class, () -> interceptor("evictBefore", String.class)
        .invoke(new Object[]{"a"}, () -> { throw new InvocationTargetException(new RuntimeException()); }));
    assertNull(cache.get("a"));
    CacheMethodInterceptor put = interceptor("update", String.class, String.class);
    cache.put("a", "cached");
    put.invoke(new Object[]{"a", "body"}, () -> Payload.badRequest());
    assertEquals("cached", cache.get("a"));
    put.invoke(new Object[]{"a", "body"}, () -> null);
    assertNull(cache.get("a"));
    CacheMethodInterceptor conditional = interceptor("conditional", String.class, int.class);
    AtomicInteger calls = new AtomicInteger();
    for (int i = 0; i < 2; i++) conditional.invoke(new Object[]{"x", 0}, () -> "v" + calls.incrementAndGet());
    assertEquals(2, calls.get());
    for (int i = 0; i < 2; i++) conditional.invoke(new Object[]{"x", 1}, () -> "v" + calls.incrementAndGet());
    assertEquals(3, calls.get());
  }

  @Test public void selected_composite_keys_are_stable_and_validation_is_explicit() throws Exception {
    CacheMethodInterceptor interceptor = interceptor("multiple", int[].class, String.class, String.class);
    AtomicInteger calls = new AtomicInteger();
    int[] array = {1, 2};
    assertEquals("value", interceptor.invoke(new Object[]{array, "b", "ignored"}, () -> { calls.incrementAndGet(); return "value"; }));
    array[0] = 8;
    assertEquals("value", interceptor.invoke(new Object[]{new int[]{1, 2}, "b", "other"}, () -> { calls.incrementAndGet(); return "wrong"; }));
    assertEquals(1, calls.get());
    assertThrows(IllegalArgumentException.class, () -> interceptor("invalid"));
    assertNull(CacheMethodInterceptor.forMethod(Methods.class.getMethod("ordinary"), () -> manager));
    CacheMethodInterceptor disabled = CacheMethodInterceptor.forMethod(Methods.class.getMethod("read", String.class), () -> null);
    disabled.invoke(new Object[]{"a"}, () -> calls.incrementAndGet());
    disabled.invoke(new Object[]{"a"}, () -> calls.incrementAndGet());
    assertEquals(3, calls.get());
  }

  @Test public void asynchronous_completion_does_not_repopulate_after_eviction() throws Exception {
    CacheMethodInterceptor future = interceptor("future", String.class);
    CompletableFuture<String> pending = new CompletableFuture<>();
    @SuppressWarnings("unchecked")
    CompletableFuture<String> response = (CompletableFuture<String>) future.invoke(new Object[]{"a"}, () -> pending);
    interceptor("evict", String.class).invoke(new Object[]{"a"}, () -> null);
    pending.complete("stale");
    assertEquals("stale", response.join());
    assertNull(manager.getCache("values").get("a"));
    @SuppressWarnings("unchecked")
    CompletableFuture<String> fresh = (CompletableFuture<String>) future.invoke(new Object[]{"a"}, () -> CompletableFuture.completedFuture("fresh"));
    assertEquals("fresh", fresh.join());
    @SuppressWarnings("unchecked")
    CompletableFuture<String> hit = (CompletableFuture<String>) future.invoke(new Object[]{"a"}, () -> { throw new AssertionError(); });
    assertEquals("fresh", hit.join());
  }

  @Test public void null_errors_and_failed_futures_never_poison_cache() throws Exception {
    CacheMethodInterceptor read = interceptor("read", String.class);
    AtomicInteger calls = new AtomicInteger();
    for (int i = 0; i < 2; i++) {
      assertNull(read.invoke(new Object[]{"null"}, () -> { calls.incrementAndGet(); return null; }));
      assertTrue(((Payload) read.invoke(new Object[]{"error"}, () -> {
        calls.incrementAndGet();
        return Payload.badRequest();
      })).isError());
    }
    assertEquals(4, calls.get());
    manager.<String>getCache("values").put("a", "previous");
    long before = manager.httpGeneration();
    CompletableFuture<String> failed = new CompletableFuture<>();
    failed.completeExceptionally(new IllegalStateException("failure"));
    @SuppressWarnings("unchecked")
    CompletableFuture<String> result = (CompletableFuture<String>)
        interceptor("futureUpdate", String.class).invoke(new Object[]{"a"}, () -> failed);
    assertThrows(CompletionException.class, result::join);
    assertEquals("previous", manager.<String>getCache("values").get("a"));
    assertEquals(before, manager.httpGeneration());
  }

  @Test public void concurrent_requests_load_one_value() throws Exception {
    CacheMethodInterceptor read = interceptor("read", String.class);
    AtomicInteger calls = new AtomicInteger();
    ExecutorService pool = Executors.newFixedThreadPool(8);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<?>> tasks = new ArrayList<>();
    try {
      for (int i = 0; i < 8; i++) tasks.add(pool.submit(() -> {
        start.await();
        assertEquals("value", read.invoke(new Object[]{"a"}, () -> { calls.incrementAndGet(); return "value"; }));
        return null;
      }));
      start.countDown();
      for (Future<?> task : tasks) task.get(10, TimeUnit.SECONDS);
      assertEquals(1, calls.get());
    } finally { pool.shutdownNow(); }
  }

  @Test public void backend_failures_do_not_stop_invocation() throws Exception {
    manager.createCache("values", new CacheStore<Object>() {
      public Object get(Object key) { throw new IllegalStateException("offline"); }
      public void put(Object key, Object value) { throw new IllegalStateException("offline"); }
      public void evict(Object key) { throw new IllegalStateException("offline"); }
      public void clear() { throw new IllegalStateException("offline"); }
      public long size() { return 0; }
    });
    assertEquals("result", interceptor("read", String.class).invoke(new Object[]{"a"}, () -> "result"));
    assertEquals("result", interceptor("update", String.class, String.class).invoke(new Object[]{"a", "x"}, () -> "result"));
  }
}

