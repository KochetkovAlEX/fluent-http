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

import java.lang.annotation.*;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import net.codestory.http.annotations.*;
import net.codestory.http.cache.*;
import net.codestory.http.payload.Payload;
import net.codestory.http.testhelpers.ProdWebServerRule;
import org.junit.*;
import static org.junit.Assert.*;

public class ResourceCacheIntegrationTest {
  @Rule public ProdWebServerRule server = new ProdWebServerRule();
  private final HttpClient client = HttpClient.newHttpClient();
  private static final CacheConfiguration CONFIG = CacheConfiguration.builder().ttl(Duration.ofMinutes(5)).build();

  public static class Product {
    public String id;
    public String name;
    public Product() { }
    Product(String id, String name) { this.id = id; this.name = name; }
  }

  @Prefix("/api")
  public static class ProductResource {
    final ConcurrentMap<String, Product> products = new ConcurrentHashMap<>();
    final AtomicInteger reads = new AtomicInteger();
    final AtomicInteger conditionReads = new AtomicInteger();
    final AtomicInteger asyncReads = new AtomicInteger();

    @Get("/products/:id") @Cacheable("products")
    public Product get(@CacheKey String id) { reads.incrementAndGet(); return products.get(id); }

    @Post("/products") @CacheEvict(value = "products", allEntries = true)
    public Payload create(Product product) { products.put(product.id, product); return Payload.created(); }

    @Put("/products/:id") @CachePut("products")
    public Product update(@CacheKey String id, Product product) {
      products.put(id, product);
      return product;
    }

    @Get("/conditional/:id") @Cacheable("conditional") @CacheCondition("#p0 != 'skip'")
    public String conditional(@CacheKey String id) { return id + ":" + conditionReads.incrementAndGet(); }

    @Get("/async/:id") @Cacheable("async")
    public CompletableFuture<String> async(@CacheKey String id) {
      asyncReads.incrementAndGet();
      return CompletableFuture.completedFuture("async:" + id);
    }
  }

  private HttpResponse<String> send(String method, String path, String body, String... headers) throws Exception {
    HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + path));
    if (body == null) builder.method(method, HttpRequest.BodyPublishers.noBody());
    else builder.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body));
    for (int i = 0; i < headers.length; i += 2) builder.header(headers[i], headers[i + 1]);
    return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
  }

  @Test public void product_resource_put_and_evict_invalidate_http_and_method_caches() throws Exception {
    ProductResource resource = new ProductResource();
    resource.products.put("1", new Product("1", "original"));
    AtomicReference<CacheManager> manager = new AtomicReference<>();
    server.configure(routes -> {
      routes.enableCaching(CONFIG).cache("/api/products/*", "products", CONFIG).add(resource);
      manager.set(routes.getCacheManager());
    });
    assertTrue(send("GET", "/api/products/1", null).body().contains("original"));
    assertTrue(send("GET", "/api/products/1", null).body().contains("original"));
    assertEquals(1, resource.reads.get());
    assertEquals(200, send("PUT", "/api/products/1", "{\"id\":\"1\",\"name\":\"updated\"}").statusCode());
    assertTrue(send("GET", "/api/products/1", null).body().contains("updated"));
    assertEquals(1, resource.reads.get());
    assertEquals("updated", manager.get().<Product>getCache("products").get("1").name);
    assertEquals(201, send("POST", "/api/products", "{\"id\":\"1\",\"name\":\"created\"}").statusCode());
    assertTrue(send("GET", "/api/products/1", null).body().contains("created"));
    assertEquals(2, resource.reads.get());
  }

  @Test public void conditions_programmatic_keys_async_and_disabled_caching() throws Exception {
    ProductResource resource = new ProductResource();
    resource.products.put("1", new Product("1", "repository"));
    AtomicReference<CacheManager> manager = new AtomicReference<>();
    server.configure(routes -> {
      routes.enableCaching(CONFIG).add(resource);
      manager.set(routes.getCacheManager());
      manager.get().<Product>getCache("products").put("1", new Product("1", "programmatic"));
    });
    assertTrue(send("GET", "/api/products/1", null).body().contains("programmatic"));
    assertEquals(0, resource.reads.get());
    assertEquals("ok:1", send("GET", "/api/conditional/ok", null).body());
    assertEquals("ok:1", send("GET", "/api/conditional/ok", null).body());
    assertEquals("skip:2", send("GET", "/api/conditional/skip", null).body());
    assertEquals("skip:3", send("GET", "/api/conditional/skip", null).body());
    assertEquals("async:a", send("GET", "/api/async/a", null).body());
    assertEquals("async:a", send("GET", "/api/async/a", null).body());
    assertEquals(1, resource.asyncReads.get());

    ProductResource disabled = new ProductResource();
    disabled.products.put("1", new Product("1", "fresh"));
    server.configure(routes -> routes.add(disabled));
    send("GET", "/api/products/1", null);
    send("GET", "/api/products/1", null);
    assertEquals(2, disabled.reads.get());
  }

  @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.METHOD) public @interface Gate { }
  @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.METHOD) public @interface AddedHeader { }

  public static class SecuredResource {
    final AtomicInteger calls = new AtomicInteger();
    @Get("/secure") @Gate @AddedHeader @Cacheable("secure")
    public String get() { return "secret-" + calls.incrementAndGet(); }
  }

  @Test public void around_security_and_after_annotations_run_even_on_http_and_method_cache_hits() throws Exception {
    SecuredResource resource = new SecuredResource();
    server.configure(routes -> routes.enableCaching(CONFIG)
        .registerAroundAnnotation(Gate.class, (gate, context, next) ->
            "allow".equals(context.header("X-Gate")) ? next.apply(context) : Payload.forbidden())
        .registerAfterAnnotation(AddedHeader.class, (annotation, context, payload) -> payload.withHeader("X-After", "present"))
        .add(resource));
    HttpResponse<String> first = send("GET", "/secure", null, "X-Gate", "allow");
    assertEquals(200, first.statusCode());
    assertEquals("present", first.headers().firstValue("X-After").get());
    HttpResponse<String> denied = send("GET", "/secure", null, "X-Gate", "deny");
    assertEquals(403, denied.statusCode());
    assertEquals("present", denied.headers().firstValue("X-After").get());
    assertEquals("secret-1", send("GET", "/secure", null, "X-Gate", "allow").body());
    assertEquals(1, resource.calls.get());
  }
}

