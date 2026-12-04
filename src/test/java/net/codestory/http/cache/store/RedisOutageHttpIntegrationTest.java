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

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.codestory.http.cache.CacheConfiguration;
import net.codestory.http.cache.filter.CachedHttpResponse;
import net.codestory.http.cache.serializer.GzipCacheCompressor;
import net.codestory.http.cache.serializer.JavaCacheSerializer;
import net.codestory.http.cache.serializer.VersionedCacheCodec;
import net.codestory.http.testhelpers.ProdWebServerRule;
import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import redis.clients.jedis.JedisPool;
import static org.junit.Assert.*;

/** Opt-in test coordinated by an external runner that stops and restarts a real Redis. */
public class RedisOutageHttpIntegrationTest {
  @Rule public ProdWebServerRule server = new ProdWebServerRule();

  @Test public void http_handler_survives_redis_outage_and_cache_recovers() throws Exception {
    String directory = System.getenv("FLUENT_HTTP_OUTAGE_DIR");
    String host = System.getenv("FLUENT_HTTP_REDIS_HOST");
    Assume.assumeTrue("Requires an externally controlled Redis", directory != null && host != null);
    Path signals = Path.of(directory);
    AtomicInteger calls = new AtomicInteger();
    int port = Integer.parseInt(System.getenv().getOrDefault("FLUENT_HTTP_REDIS_PORT", "6379"));
    try (JedisPool pool = new JedisPool(host, port)) {
      JavaCacheSerializer serializer = new JavaCacheSerializer();
      VersionedCacheCodec codec = new VersionedCacheCodec("outage", serializer, new GzipCacheCompressor(), 65536);
      RedisCacheStore<CachedHttpResponse> store = new RedisCacheStore<>(pool, "outage-" + UUID.randomUUID(),
          Duration.ofMinutes(5), serializer, codec, CachedHttpResponse.class);
      server.configure(routes -> {
        routes.getCacheManager().createCache("redis-http", store);
        routes.cache("/redis-outage", "redis-http", CacheConfiguration.builder().build());
        routes.get("/redis-outage", () -> "origin-" + calls.incrementAndGet());
      });
      HttpClient client = HttpClient.newHttpClient();
      HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + server.port() + "/redis-outage"))
          .timeout(Duration.ofSeconds(15)).build();
      assertEquals("origin-1", get(client, request));
      assertEquals("origin-1", get(client, request));
      assertEquals(1, calls.get());
      Files.createFile(signals.resolve("outage-ready"));
      await(signals.resolve("redis-stopped"));
      assertEquals("origin-2", get(client, request));
      assertEquals("origin-3", get(client, request));
      Files.createFile(signals.resolve("outage-verified"));
      await(signals.resolve("redis-resumed"));
      assertEquals("origin-4", get(client, request));
      assertEquals("origin-4", get(client, request));
      assertEquals(4, calls.get());
    }
  }

  private static String get(HttpClient client, HttpRequest request) throws Exception {
    HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
    assertEquals(200, response.statusCode());
    return response.body();
  }

  private static void await(Path signal) throws Exception {
    long deadline = System.nanoTime() + Duration.ofMinutes(3).toNanos();
    while (!Files.exists(signal) && System.nanoTime() < deadline) Thread.sleep(100);
    assertTrue("Timed out waiting for " + signal, Files.exists(signal));
  }
}
