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

import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Map;
import net.codestory.http.Request;
import net.codestory.http.payload.Payload;

/** Evaluates conditional GET requests against the final cached representation. */
public final class ConditionalRequestEvaluator {
  private ConditionalRequestEvaluator() { }

  /** Returns true when an If-None-Match or If-Modified-Since condition permits 304. */
  public static boolean isNotModified(Request request, Payload payload) {
    if (payload.code() != 200 || (!"GET".equalsIgnoreCase(request.method()) && !"HEAD".equalsIgnoreCase(request.method()))) return false;
    String ifNoneMatch = request.header("If-None-Match");
    if (ifNoneMatch != null) {
      String expected = normalizeEtag(header(payload, "ETag"));
      for (String candidate : ifNoneMatch.split(",")) {
        if (candidate.trim().equals("*") || (!expected.isEmpty() && normalizeEtag(candidate).equals(expected))) return true;
      }
      return false;
    }
    String since = request.header("If-Modified-Since");
    String modified = header(payload, "Last-Modified");
    if (since != null && modified != null) {
      try {
        Instant a = ZonedDateTime.parse(since, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        Instant b = ZonedDateTime.parse(modified, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant();
        return !b.isAfter(a);
      } catch (DateTimeParseException ignored) { return false; }
    }
    return false;
  }

  private static String header(Payload payload, String name) {
    for (Map.Entry<String, String> entry : payload.headers().entrySet())
      if (entry.getKey().equalsIgnoreCase(name)) return entry.getValue();
    return null;
  }

  private static String normalizeEtag(String value) {
    if (value == null) return "";
    String tag = value.trim();
    if (tag.startsWith("W/")) tag = tag.substring(2).trim();
    return tag.length() >= 2 && tag.startsWith("\"") && tag.endsWith("\"") ? tag.substring(1, tag.length() - 1) : tag;
  }
}

