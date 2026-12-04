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

import java.net.URI;
import java.net.http.*;
import java.util.concurrent.atomic.AtomicInteger;
import net.codestory.http.cache.CacheConfiguration;
import net.codestory.http.cache.annotation.Cacheable;
import net.codestory.http.cache.annotation.CacheMethodInterceptor;
import net.codestory.http.testhelpers.ProdWebServerRule;
import org.junit.Rule;
import org.junit.Test;
import static org.junit.Assert.*;

/** Small repeatable smoke benchmark; results are diagnostic, not a performance gate. */
public class CachePerformanceTest {
  @Rule public ProdWebServerRule server = new ProdWebServerRule();
  private static volatile Object sink;

  public static class AnnotatedHandler {
    @Cacheable("benchmark") public String handle() { return "payload"; }
  }

  @Test public void measure_disabled_annotation_interceptor_overhead() throws Exception {
    java.lang.reflect.Method method = AnnotatedHandler.class.getMethod("handle");
    AnnotatedHandler target = new AnnotatedHandler();
    CacheMethodInterceptor interceptor = CacheMethodInterceptor.forMethod(method, () -> null);
    Object[] args = new Object[0];
    CacheMethodInterceptor.Invocation invocation = () -> method.invoke(target, args);
    for (int i = 0; i < 100_000; i++) {
      sink = invocation.proceed();
      sink = interceptor.invoke(args, invocation);
    }
    int count = 1_000_000;
    long start = System.nanoTime();
    for (int i = 0; i < count; i++) sink = invocation.proceed();
    long baseline = System.nanoTime() - start;
    start = System.nanoTime();
    for (int i = 0; i < count; i++) sink = interceptor.invoke(args, invocation);
    long disabled = System.nanoTime() - start;
    assertEquals("payload", sink);
    System.out.printf("Disabled interceptor: direct=%.1f ns/call intercepted=%.1f ns/call delta=%.1f ns/call%n",
        (double) baseline / count, (double) disabled / count, (double) (disabled - baseline) / count);
  }

  @Test public void measure_http_request_overhead_with_cache_disabled_and_enabled() throws Exception {
    HttpClient client = HttpClient.newHttpClient();
    AtomicInteger calls = new AtomicInteger();
    HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + "/bench")).build();
    server.configure(routes -> routes.get("/bench", () -> { calls.incrementAndGet(); return "payload"; }));
    run(client, request, 30);
    long disabled = run(client, request, 100);
    calls.set(0);
    server.configure(routes -> routes.cache("/bench", "bench", CacheConfiguration.builder().build())
        .get("/bench", () -> { calls.incrementAndGet(); return "payload"; }));
    run(client, request, 30);
    long enabled = run(client, request, 100);
    assertEquals(1, calls.get());
    assertTrue(disabled > 0 && enabled > 0);
    System.out.printf("HTTP benchmark disabled=%.3f ms/request enabled=%.3f ms/request ratio=%.3f%n",
        disabled / 100_000_000.0, enabled / 100_000_000.0, (double) enabled / disabled);
  }

  @Test public void repeated_requests_to_expensive_handler_are_faster_when_cached() throws Exception {
    HttpClient client = HttpClient.newHttpClient();
    AtomicInteger calls = new AtomicInteger();
    HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + "/bench")).build();
    server.configure(routes -> routes.get("/bench", () -> {
      calls.incrementAndGet();
      Thread.sleep(15);
      return "payload";
    }));
    run(client, request, 10);
    long disabled = run(client, request, 30);
    calls.set(0);
    server.configure(routes -> routes.cache("/bench", "expensive", CacheConfiguration.builder().build())
        .get("/bench", () -> {
          calls.incrementAndGet();
          Thread.sleep(15);
          return "payload";
        }));
    run(client, request, 10);
    long enabled = run(client, request, 30);
    assertEquals(1, calls.get());
    System.out.printf("Expensive HTTP handler: disabled=%.3f ms/request enabled=%.3f ms/request ratio=%.3f%n",
        disabled / 30_000_000.0, enabled / 30_000_000.0, (double) enabled / disabled);
    assertTrue("Cached requests should be faster for a 15 ms handler", enabled < disabled * 0.8);
  }

  private long run(HttpClient client, HttpRequest request, int iterations) throws Exception {
    long start = System.nanoTime();
    for (int i = 0; i < iterations; i++) {
      HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
      assertEquals(200, response.statusCode());
      assertEquals("payload", response.body());
    }
    return System.nanoTime() - start;
  }
}

