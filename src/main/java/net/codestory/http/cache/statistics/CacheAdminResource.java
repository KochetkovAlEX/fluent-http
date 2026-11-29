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

import java.util.*;
import java.util.function.Predicate;
import net.codestory.http.Context;
import net.codestory.http.annotations.*;
import net.codestory.http.cache.*;
import net.codestory.http.payload.Payload;
import net.codestory.http.routes.Routes;

/** Explicitly registered cache administration resource with mandatory authorization. */
public final class CacheAdminResource {
  private final CacheManager manager;
  private final Predicate<Context> authorized;

  /** Creates an admin resource; the predicate must authorize both read and clear operations. */
  public CacheAdminResource(CacheManager manager, Predicate<Context> authorized) {
    this.manager = Objects.requireNonNull(manager, "manager");
    this.authorized = Objects.requireNonNull(authorized, "authorized");
  }

  /** Explicitly registers the resource under /admin/cache. */
  public static void register(Routes routes, Predicate<Context> authorized) {
    Objects.requireNonNull(routes, "routes");
    routes.add("/admin/cache", new CacheAdminResource(routes.getCacheManager(), authorized));
  }

  /** Returns current cache statistics. */
  @Get("/stats")
  public Payload stats(Context context) {
    if (!authorized.test(context)) return noStore(Payload.forbidden());
    Map<String, Map<String, Object>> result = new TreeMap<>();
    for (String name : manager.getCacheNames()) {
      manager.findCache(name).ifPresent(cache -> {
        CacheStatistics stats = cache.getStatistics();
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("hits", stats.getHitCount());
        values.put("misses", stats.getMissCount());
        values.put("hitRate", stats.getHitRate());
        values.put("missRate", stats.getMissRate());
        values.put("size", stats.getSize());
        result.put(name, values);
      });
    }
    return noStore(new Payload("application/json;charset=UTF-8", result));
  }

  /** Clears an existing cache on POST, without creating missing caches. */
  @Post("/clear/:cacheName")
  public Payload clear(String cacheName, Context context) {
    if (!authorized.test(context)) return noStore(Payload.forbidden());
    if (cacheName == null || cacheName.trim().isEmpty()) return noStore(Payload.badRequest());
    return noStore(manager.clearCache(cacheName) ? Payload.ok() : Payload.notFound());
  }

  private static Payload noStore(Payload payload) { return payload.withHeader("Cache-Control", "no-store"); }
}

