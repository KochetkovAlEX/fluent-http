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

import java.io.IOException;
import java.io.Serializable;
import java.util.*;
import java.util.function.Supplier;
import net.codestory.http.Context;
import net.codestory.http.Query;
import net.codestory.http.cache.Cache;
import net.codestory.http.cache.CacheConfiguration;
import net.codestory.http.filters.Filter;
import net.codestory.http.filters.PayloadSupplier;
import net.codestory.http.misc.Dates;
import net.codestory.http.misc.Md5;
import net.codestory.http.payload.Payload;
import net.codestory.http.routes.UriParser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** HTTP response cache. Authentication filters must run outside this filter. */
public final class CacheFilter implements Filter {
  private static final Logger LOG = LoggerFactory.getLogger(CacheFilter.class);
  private static final int MAX_BODY = 1024 * 1024;
  private final List<Rule> rules;
  private final Snapshotter snapshotter;
  private final boolean preserveRawContent;
  private final Supplier<String> generation;
  private final Object[] locks = new Object[64];

  /** Renders a cacheable payload into bounded bytes without writing to the response. */
  @FunctionalInterface public interface Snapshotter extends Serializable {
    /** Returns null for content that cannot safely be cached. */
    Payload snapshot(Context context, Payload payload, int maxBytes) throws IOException;
  }

  /** Creates a filter with ordered route rules and a response renderer. */
  public CacheFilter(List<Rule> rules, Snapshotter snapshotter, boolean preserveRawContent, Supplier<String> generation) {
    this.rules = Collections.unmodifiableList(new ArrayList<>(rules));
    this.snapshotter = Objects.requireNonNull(snapshotter, "snapshotter");
    this.preserveRawContent = preserveRawContent;
    this.generation = Objects.requireNonNull(generation, "generation");
    Arrays.setAll(locks, i -> new Object());
  }

  /** Immutable policy for a URI pattern and its associated cache. */
  public static final class Rule {
    private final String pattern;
    private final UriParser parser;
    private final String wildcardPrefix;
    private final Cache<CachedHttpResponse> cache;
    private final CacheConfiguration configuration;
    private final List<String> vary;

    /** Creates a policy. A trailing /* matches descendants of the given path. */
    public Rule(String pattern, Cache<CachedHttpResponse> cache, CacheConfiguration configuration, List<String> vary) {
      this.pattern = Objects.requireNonNull(pattern, "pattern");
      if (!pattern.startsWith("/")) throw new IllegalArgumentException("Cache pattern must start with /");
      this.wildcardPrefix = pattern.endsWith("/*") ? pattern.substring(0, pattern.length() - 1) : null;
      if (pattern.indexOf('*') >= 0 && wildcardPrefix == null) throw new IllegalArgumentException("Only a trailing /* wildcard is supported");
      this.parser = wildcardPrefix == null ? new UriParser(pattern) : null;
      this.cache = Objects.requireNonNull(cache, "cache");
      this.configuration = Objects.requireNonNull(configuration, "configuration");
      LinkedHashSet<String> names = new LinkedHashSet<>();
      for (String name : vary) {
        Objects.requireNonNull(name, "vary header");
        if (!name.matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+")) throw new IllegalArgumentException("Invalid Vary header: " + name);
        names.add(name.toLowerCase(Locale.ROOT));
      }
      this.vary = Collections.unmodifiableList(new ArrayList<>(names));
    }
    boolean matches(String uri) { return wildcardPrefix == null ? parser.matches(uri) : uri.startsWith(wildcardPrefix); }
    int priority() { return wildcardPrefix == null ? 100000 + pattern.length() : wildcardPrefix.length(); }
  }

  @Override public boolean matches(String uri, Context context) {
    return "GET".equalsIgnoreCase(context.method()) && findRule(uri) != null;
  }

  private Rule findRule(String uri) {
    Rule best = null;
    for (Rule rule : rules) if (rule.matches(uri) && (best == null || rule.priority() > best.priority())) best = rule;
    return best;
  }

  @Override public Payload apply(String uri, Context context, PayloadSupplier next) throws Exception {
    Rule rule = findRule(uri);
    if (rule == null || isPrivateRequest(context) || responseTouched(context)) return next.get();
    String key = key(rule, uri, context);
    boolean bypass = hasDirective(context.header("Cache-Control"), "no-cache")
        || hasDirective(context.header("Cache-Control"), "max-age=0");
    synchronized (locks[(key.hashCode() & 0x7fffffff) % locks.length]) {
      CachedHttpResponse cached = bypass ? null : get(rule, key);
      if (cached != null) return cached.toPayload();
      Payload original = next.get();
      if (responseTouched(context) || !cacheable(original, rule)
          || (preserveRawContent && !(original.rawContent() instanceof String) && !(original.rawContent() instanceof byte[]))) return original;
      Payload snapshot;
      try { snapshot = snapshotter.snapshot(context, original, MAX_BODY); }
      catch (IOException | RuntimeException e) {
        LOG.warn("Unable to snapshot HTTP response; bypassing cache", e);
        return original;
      }
      if (snapshot == null) return original;
      prepare(snapshot, rule);
      CachedHttpResponse created = new CachedHttpResponse(snapshot, original.rawContent());
      try { rule.cache.put(key, created); }
      catch (RuntimeException e) { LOG.warn("HTTP cache write failed", e); }
      return created.toPayload();
    }
  }

  private CachedHttpResponse get(Rule rule, String key) {
    try { return rule.cache.get(key); }
    catch (RuntimeException e) { LOG.warn("HTTP cache read failed", e); return null; }
  }

  private boolean isPrivateRequest(Context context) {
    return context.header("Authorization") != null || context.header("Cookie") != null
        || context.currentUser() != null || context.header("Range") != null
        || hasDirective(context.header("Cache-Control"), "no-store");
  }

  private boolean responseTouched(Context context) {
    return !(context.response() instanceof TrackingResponse) || ((TrackingResponse) context.response()).touched();
  }

  private boolean cacheable(Payload payload, Rule rule) {
    if (payload.code() != 200 || !payload.cookies().isEmpty()) return false;
    String control = header(payload, "Cache-Control");
    if (hasDirective(control, "private") || hasDirective(control, "no-store") || hasDirective(control, "no-cache")) return false;
    if (header(payload, "Set-Cookie") != null || header(payload, "Content-Encoding") != null) return false;
    String vary = header(payload, "Vary");
    if (vary != null) {
      for (String name : vary.split(",")) {
        String normalized = name.trim().toLowerCase(Locale.ROOT);
        if (!normalized.equals("accept-encoding") && !rule.vary.contains(normalized)) return false;
      }
    }
    return true;
  }

  private void prepare(Payload payload, Rule rule) {
    removeHeader(payload, "Content-Length");
    String etag = header(payload, "ETag");
    if (etag == null) setHeader(payload, "ETag", "W/\"" + Md5.of((byte[]) payload.rawContent()) + "\"");
    if (header(payload, "Last-Modified") == null) setHeader(payload, "Last-Modified", Dates.toRfc1123(System.currentTimeMillis()));
    if (header(payload, "Cache-Control") == null) {
      long seconds = rule.configuration.getTtl().getSeconds();
      setHeader(payload, "Cache-Control", seconds == 0 ? "no-cache" : "public, max-age=" + seconds);
    }
    LinkedHashMap<String, String> vary = new LinkedHashMap<>();
    String existing = header(payload, "Vary");
    if (existing != null) for (String name : existing.split(",")) vary.put(name.trim().toLowerCase(Locale.ROOT), name.trim());
    for (String name : rule.vary) vary.putIfAbsent(name, name);
    vary.putIfAbsent("accept-encoding", "Accept-Encoding");
    setHeader(payload, "Vary", String.join(", ", vary.values()));
  }

  private static boolean hasDirective(String value, String directive) {
    if (value == null) return false;
    for (String part : value.split(",")) {
      String item = part.trim().toLowerCase(Locale.ROOT);
      if (item.equals(directive) || item.startsWith(directive + "=")) return true;
    }
    return false;
  }

  private static String header(Payload payload, String name) {
    for (Map.Entry<String, String> entry : payload.headers().entrySet()) if (entry.getKey().equalsIgnoreCase(name)) return entry.getValue();
    return null;
  }
  private static void removeHeader(Payload payload, String name) {
    payload.headers().keySet().removeIf(key -> key.equalsIgnoreCase(name));
  }
  private static void setHeader(Payload payload, String name, String value) {
    removeHeader(payload, name);
    payload.withHeader(name, value);
  }

  private String key(Rule rule, String uri, Context context) {
    StringBuilder key = new StringBuilder("http:v1:");
    append(key, generation.get());
    append(key, rule.pattern);
    append(key, uri);
    Query query = context.query();
    List<String> names = new ArrayList<>(query.keys());
    Collections.sort(names);
    for (String name : names) {
      append(key, name);
      List<String> values = new ArrayList<>();
      query.all(name).forEach(values::add);
      append(key, Integer.toString(values.size()));
      values.forEach(value -> append(key, value));
    }
    append(key, "#vary");
    for (String name : rule.vary) {
      append(key, name);
      List<String> values = context.headers(name);
      if (values == null || values.isEmpty()) append(key, null);
      else {
        append(key, Integer.toString(values.size()));
        values.forEach(value -> append(key, value));
      }
    }
    return key.toString();
  }

  private static void append(StringBuilder builder, String value) {
    if (value == null) builder.append("-1:");
    else builder.append(value.length()).append(':').append(value);
  }
}

