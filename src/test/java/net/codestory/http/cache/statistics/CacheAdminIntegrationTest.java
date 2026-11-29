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
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.codestory.http.cache.*;
import net.codestory.http.testhelpers.ProdWebServerRule;
import org.junit.Rule;
import org.junit.Test;
import static org.junit.Assert.*;

public class CacheAdminIntegrationTest {
  @Rule public ProdWebServerRule server = new ProdWebServerRule();
  private final HttpClient client = HttpClient.newHttpClient();

  private HttpResponse<String> request(String method, String path, boolean authorized) throws Exception {
    HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + path))
        .method(method, HttpRequest.BodyPublishers.noBody());
    if (authorized) builder.header("X-Admin", "allow");
    return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
  }

  @Test public void admin_is_opt_in_protected_no_store_and_clears_existing_cache() throws Exception {
    AtomicReference<CacheManager> manager = new AtomicReference<>();
    server.configure(routes -> routes.enableCaching(CacheConfiguration.builder().ttl(Duration.ofSeconds(30)).build()));
    assertEquals(404, request("GET", "/admin/cache/stats", true).statusCode());
    server.configure(routes -> {
      routes.enableCaching(CacheConfiguration.builder().ttl(Duration.ofSeconds(30)).build());
      manager.set(routes.getCacheManager());
      Cache<String> cache = manager.get().getCache("products");
      cache.put("id", "item");
      cache.get("id");
      cache.get("missing");
      CacheAdminResource.register(routes, context -> "allow".equals(context.header("X-Admin")));
    });
    assertEquals(403, request("GET", "/admin/cache/stats", false).statusCode());
    assertEquals(403, request("POST", "/admin/cache/clear/products", false).statusCode());
    HttpResponse<String> stats = request("GET", "/admin/cache/stats", true);
    assertEquals(200, stats.statusCode());
    assertEquals("no-store", stats.headers().firstValue("Cache-Control").get());
    assertTrue(stats.body().contains("\"products\""));
    assertTrue(stats.body().contains("\"hits\":1"));
    assertTrue(stats.body().contains("\"misses\":1"));
    assertEquals(404, request("POST", "/admin/cache/clear/missing", true).statusCode());
    assertFalse(manager.get().getCacheNames().contains("missing"));
    assertEquals(405, request("GET", "/admin/cache/clear/products", true).statusCode());
    long before = manager.get().httpGeneration();
    assertEquals(200, request("POST", "/admin/cache/clear/products", true).statusCode());
    assertNull(manager.get().getCache("products").get("id"));
    assertTrue(manager.get().httpGeneration() > before);
    assertTrue(request("GET", "/admin/cache/stats", true).body().contains("\"size\":0"));
  }

  @Test public void admin_clear_invalidates_http_snapshot_too() throws Exception {
    AtomicInteger loads = new AtomicInteger();
    server.configure(routes -> {
      routes.cache("/items", "items", CacheConfiguration.builder().build());
      CacheAdminResource.register(routes, context -> true);
      routes.get("/items", () -> "value-" + loads.incrementAndGet());
    });
    assertEquals("value-1", request("GET", "/items", true).body());
    assertEquals("value-1", request("GET", "/items", true).body());
    assertEquals(200, request("POST", "/admin/cache/clear/items", true).statusCode());
    assertEquals("value-2", request("GET", "/items", true).body());
  }

  @Test public void constructor_rejects_missing_authorization() {
    assertThrows(NullPointerException.class, () -> new CacheAdminResource(new CacheManager(), null));
    assertFalse(new net.codestory.http.io.ClasspathScanner()
        .getTypesAnnotatedWith("net.codestory.http.cache.statistics", net.codestory.http.annotations.Prefix.class)
        .contains(CacheAdminResource.class));
  }
}

