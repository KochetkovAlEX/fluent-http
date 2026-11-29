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
package net.codestory.http.cache.filter;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.codestory.http.cache.*;
import net.codestory.http.payload.Payload;
import net.codestory.http.testhelpers.ProdWebServerRule;
import org.junit.Rule;
import org.junit.Test;
import static org.junit.Assert.*;

public class HttpCacheIntegrationTest {
  @Rule public ProdWebServerRule server = new ProdWebServerRule();
  private final HttpClient client = HttpClient.newHttpClient();
  private static final CacheConfiguration CONFIG = CacheConfiguration.builder().ttl(Duration.ofMinutes(5)).maxSize(50).build();

  private HttpResponse<String> request(String path, String... headers) throws Exception {
    HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + path)).GET();
    for (int i = 0; i < headers.length; i += 2) request.header(headers[i], headers[i + 1]);
    return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  @Test public void etag_modified_since_and_precedence_on_cached_and_first_requests() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    AtomicReference<CacheManager> manager = new AtomicReference<>();
    server.configure(routes -> {
      routes.cache("/items/*", "items", CONFIG);
      manager.set(routes.getCacheManager());
      routes.get("/items/:id", (ctx, id) -> "value-" + calls.incrementAndGet());
    });
    HttpResponse<String> first = request("/items/1");
    assertEquals(200, first.statusCode());
    assertEquals("value-1", first.body());
    String etag = first.headers().firstValue("ETag").get();
    String lastModified = first.headers().firstValue("Last-Modified").get();
    assertEquals("public, max-age=300", first.headers().firstValue("Cache-Control").get());
    assertEquals(304, request("/items/1", "If-None-Match", etag + ", \"another\"").statusCode());
    assertEquals(304, request("/items/1", "If-Modified-Since", lastModified).statusCode());
    assertEquals(200, request("/items/1", "If-None-Match", "\"different\"", "If-Modified-Since", lastModified).statusCode());
    assertEquals(1, calls.get());
    assertEquals(1, manager.get().getCache("items").getStatistics().getSize());
    assertEquals(304, request("/items/2", "If-None-Match", "*").statusCode());
    assertEquals(2, calls.get());
  }

  @Test public void vary_and_query_parameters_isolate_representations() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    server.configure(routes -> routes.cache("/hello", "hello", CONFIG)
        .cacheWithVary("/hello", "hello", "Accept-Language")
        .get("/hello", ctx -> ctx.header("Accept-Language") + "-" + ctx.get("q") + "-" + calls.incrementAndGet()));
    HttpResponse<String> en = request("/hello?q=one", "Accept-Language", "en");
    assertTrue(en.headers().firstValue("Vary").get().toLowerCase().contains("accept-language"));
    assertEquals(en.body(), request("/hello?q=one", "Accept-Language", "en").body());
    assertNotEquals(en.body(), request("/hello?q=one", "Accept-Language", "fr").body());
    assertNotEquals(en.body(), request("/hello?q=two", "Accept-Language", "en").body());
    assertEquals(3, calls.get());
  }

  @Test public void private_requests_and_responses_and_streams_are_not_cached() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    server.configure(routes -> routes.enableCaching(CONFIG)
        .get("/auth", () -> "value-" + calls.incrementAndGet())
        .get("/cookie", () -> new Payload("value-" + calls.incrementAndGet()).withCookie("sid", "1"))
        .get("/private", () -> new Payload("value-" + calls.incrementAndGet()).withHeader("Cache-Control", "private"))
        .get("/stream", () -> new java.io.ByteArrayInputStream(("stream-" + calls.incrementAndGet()).getBytes(java.nio.charset.StandardCharsets.UTF_8))));
    request("/auth", "Authorization", "Bearer token");
    request("/auth", "Authorization", "Bearer token");
    request("/auth", "Cookie", "sid=1");
    request("/auth", "Cookie", "sid=1");
    request("/cookie"); request("/cookie");
    request("/private"); request("/private");
    assertEquals("stream-9", request("/stream").body());
    assertEquals("stream-10", request("/stream").body());
    assertEquals(10, calls.get());
  }

  @Test public void filters_run_before_lookup_and_direct_response_mutation_disables_caching() throws Exception {
    AtomicInteger filters = new AtomicInteger();
    AtomicInteger calls = new AtomicInteger();
    AtomicReference<Object> seen = new AtomicReference<>();
    server.configure(routes -> routes.filter((uri, ctx, next) -> {
      filters.incrementAndGet();
      Payload payload = next.get();
      seen.set(payload.rawContent());
      return payload;
    }).cache("/normal", "normal", CONFIG).cache("/direct", "direct", CONFIG)
      .get("/normal", () -> "hello-" + calls.incrementAndGet())
      .get("/direct", ctx -> {
        ctx.response().setHeader("X-Direct", "yes");
        return "direct-" + calls.incrementAndGet();
      }));
    HttpResponse<String> first = request("/normal");
    assertEquals("hello-1", first.body());
    assertEquals("hello-1", request("/normal").body());
    assertEquals(304, request("/normal", "If-None-Match", first.headers().firstValue("ETag").get()).statusCode());
    assertEquals("hello-1", seen.get());
    assertEquals("direct-2", request("/direct").body());
    assertEquals("direct-3", request("/direct").body());
    assertEquals(5, filters.get());
  }

  @Test public void cache_expires_and_request_no_cache_refreshes_it() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    CacheConfiguration ttl = CacheConfiguration.builder().ttl(Duration.ofMillis(300)).build();
    server.configure(routes -> routes.cache("/ttl", "ttl", ttl).get("/ttl", () -> "v" + calls.incrementAndGet()));
    assertEquals("v1", request("/ttl").body());
    assertEquals("v2", request("/ttl", "Cache-Control", "no-cache").body());
    assertEquals("v2", request("/ttl").body());
    Thread.sleep(350);
    assertEquals("v3", request("/ttl").body());
  }

  @Test public void unknown_vary_and_response_no_store_do_not_cache() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    server.configure(routes -> routes.cache("/vary", "vary", CONFIG).cache("/no-store", "no-store", CONFIG)
        .get("/vary", () -> new Payload("v" + calls.incrementAndGet()).withHeader("Vary", "User-Agent"))
        .get("/no-store", () -> new Payload("v" + calls.incrementAndGet()).withHeader("Cache-Control", "no-store")));
    assertEquals("v1", request("/vary").body());
    assertEquals("v2", request("/vary").body());
    assertEquals("v3", request("/no-store").body());
    assertEquals("v4", request("/no-store").body());
  }

  @Test public void gzip_and_identity_share_a_weak_validator_and_vary() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    server.configure(routes -> routes.cache("/gzip", "gzip", CONFIG)
        .get("/gzip", () -> "compressible-" + calls.incrementAndGet()));
    HttpResponse<String> plain = request("/gzip");
    HttpRequest zipped = HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + "/gzip"))
        .header("Accept-Encoding", "gzip").build();
    HttpResponse<byte[]> result = client.send(zipped, HttpResponse.BodyHandlers.ofByteArray());
    assertEquals("gzip", result.headers().firstValue("Content-Encoding").get());
    try (java.util.zip.GZIPInputStream stream = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(result.body()))) {
      assertEquals(plain.body(), new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
    }
    assertTrue(plain.headers().firstValue("ETag").get().startsWith("W/"));
    assertEquals(plain.headers().firstValue("ETag"), result.headers().firstValue("ETag"));
    assertTrue(result.headers().firstValue("Vary").get().toLowerCase().contains("accept-encoding"));
    assertEquals(1, calls.get());
  }

  @Test public void simultaneous_requests_share_one_cached_snapshot() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    server.configure(routes -> routes.cache("/shared", "shared", CONFIG)
        .get("/shared", () -> { calls.incrementAndGet(); Thread.sleep(40); return "one"; }));
    ExecutorService pool = Executors.newFixedThreadPool(8);
    CountDownLatch start = new CountDownLatch(1);
    List<Future<HttpResponse<String>>> futures = new ArrayList<>();
    try {
      for (int i = 0; i < 8; i++) futures.add(pool.submit(() -> { start.await(); return request("/shared"); }));
      start.countDown();
      for (Future<HttpResponse<String>> f : futures) assertEquals("one", f.get(20, TimeUnit.SECONDS).body());
      assertEquals(1, calls.get());
    } finally { pool.shutdownNow(); }
  }

  @Test public void failing_cache_store_falls_back_to_handler() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    server.configure(routes -> {
      routes.getCacheManager().createCache("broken", new net.codestory.http.cache.store.CacheStore<CachedHttpResponse>() {
        public CachedHttpResponse get(Object key) { throw new IllegalStateException("offline"); }
        public void put(Object key, CachedHttpResponse value) { throw new IllegalStateException("offline"); }
        public void evict(Object key) { }
        public void clear() { }
        public long size() { return 0; }
      });
      routes.cache("/fallback", "broken", CONFIG).get("/fallback", () -> "v" + calls.incrementAndGet());
    });
    assertEquals("v1", request("/fallback").body());
    assertEquals("v2", request("/fallback").body());
  }

  @Test public void specific_rule_beats_global_and_uncached_methods_still_work() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    server.configure(routes -> routes.enableCaching(CONFIG)
        .cache("/special", "special", CONFIG)
        .get("/special", () -> "s" + calls.incrementAndGet())
        .get("/other", () -> "o" + calls.incrementAndGet())
        .post("/special", () -> "post" + calls.incrementAndGet()));
    assertEquals("s1", request("/special").body());
    assertEquals("s1", request("/special").body());
    assertEquals("o2", request("/other").body());
    assertEquals("o2", request("/other").body());
    HttpRequest post = HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + "/special"))
        .POST(HttpRequest.BodyPublishers.noBody()).build();
    assertEquals("post3", client.send(post, HttpResponse.BodyHandlers.ofString()).body());
  }

  @Test public void fluent_url_adapter_configures_cache_and_vary() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    server.configure(routes -> routes.url("/fluent").cache("fluent", CONFIG)
        .cacheWithVary("fluent", "Accept-Language")
        .get(() -> "v" + calls.incrementAndGet()));
    assertEquals("v1", request("/fluent", "Accept-Language", "en").body());
    assertEquals("v1", request("/fluent", "Accept-Language", "en").body());
    assertEquals("v2", request("/fluent", "Accept-Language", "fr").body());
  }
}

