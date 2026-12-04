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
package net.codestory.http.cache.demo;

import java.net.HttpURLConnection;
import java.net.URL;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;
import net.codestory.http.WebServer;
import net.codestory.http.annotations.*;
import net.codestory.http.cache.*;
import net.codestory.http.cache.annotation.*;
import net.codestory.http.cache.filter.CachedHttpResponse;
import net.codestory.http.cache.serializer.*;
import net.codestory.http.cache.statistics.CacheAdminResource;
import net.codestory.http.cache.store.RedisCacheStore;
import net.codestory.http.payload.Payload;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

/** Local demonstration of resource, HTTP and Redis caching; not a production application. */
public final class CacheDemo {
  private CacheDemo() { }

  public static void main(String[] args) throws Exception {
    if (args.length == 1 && "--healthcheck".equals(args[0])) {
      HttpURLConnection connection = (HttpURLConnection) new URL("http://127.0.0.1:8080/health").openConnection();
      connection.setConnectTimeout(2000);
      connection.setReadTimeout(2000);
      if (connection.getResponseCode() != 200) System.exit(1);
      return;
    }
    String host = System.getenv().getOrDefault("REDIS_HOST", "redis");
    String token = System.getenv().getOrDefault("DEMO_ADMIN_TOKEN", "demo-token");
    JedisPool pool = new JedisPool(new JedisPoolConfig(), host, 6379, 500);
    Runtime.getRuntime().addShutdownHook(new Thread(pool::close));
    JavaCacheSerializer serializer = new JavaCacheSerializer();
    VersionedCacheCodec codec = new VersionedCacheCodec("demo-v1", serializer, new GzipCacheCompressor(), 65536);
    RedisCacheStore<CachedHttpResponse> redis = new RedisCacheStore<>(pool, "compose-demo", Duration.ofMinutes(5),
        serializer, codec, CachedHttpResponse.class);
    CacheConfiguration config = CacheConfiguration.builder().ttl(Duration.ofMinutes(5)).maxSize(1000).build();
    Products products = new Products();
    AtomicInteger redisReads = new AtomicInteger();
    new WebServer().configure(routes -> {
      routes.getCacheManager().createCache("redis-http", redis);
      routes.cache("/demo/redis", "redis-http", config)
          .cacheWithVary("/demo/redis", "redis-http", "Accept-Language");
      routes.get("/health", () -> "ok");
      routes.get("/demo/redis", context -> "origin-" + redisReads.incrementAndGet()
          + " language=" + context.header("Accept-Language"));
      routes.get("/demo/counters", () -> new Payload("application/json", Map.of(
          "productReads", products.reads.get(), "redisReads", redisReads.get())));
      routes.add(products);
      CacheAdminResource.register(routes, context -> token.equals(context.header("X-Admin-Token")));
    }).start(8080);
  }

  /** Mutable JSON DTO for the example repository. */
  public static class Product {
    public String id;
    public String name;
    public Product() { }
    Product(String id, String name) { this.id = id; this.name = name; }
  }

  /** Demonstrates cacheable reads, cache updates and eviction. */
  @Prefix("/api") public static class Products {
    private final ConcurrentMap<String, Product> items = new ConcurrentHashMap<>();
    private final AtomicInteger reads = new AtomicInteger();
    public Products() { items.put("123", new Product("123", "Laptop")); }

    @Get("/products/:id") @Cacheable("products")
    public Product get(@CacheKey String id) { reads.incrementAndGet(); return items.get(id); }

    @Put("/products/:id") @CachePut("products")
    public Product update(@CacheKey String id, Product product) {
      product.id = id;
      items.put(id, product);
      return product;
    }

    @Post("/products") @CacheEvict(value = "products", allEntries = true)
    public Payload create(Product product) { items.put(product.id, product); return Payload.created(); }
  }
}
