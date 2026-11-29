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
import net.codestory.http.testhelpers.ProdWebServerRule;
import org.junit.Rule;
import org.junit.Test;
import static org.junit.Assert.*;

/** Small repeatable smoke benchmark; results are diagnostic, not a performance gate. */
public class CachePerformanceTest {
  @Rule public ProdWebServerRule server = new ProdWebServerRule();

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

