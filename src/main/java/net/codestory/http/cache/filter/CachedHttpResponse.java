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

import java.io.Serializable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import net.codestory.http.payload.Payload;

/** Immutable, serializable representation of a cacheable HTTP response. */
public final class CachedHttpResponse implements Serializable {
  private static final long serialVersionUID = 1L;
  private final String contentType;
  private final byte[] body;
  private final String stringBody;
  private final int status;
  private final Map<String, String> headers;

  /** Copies a materialized payload into a detached snapshot. */
  public CachedHttpResponse(Payload payload, Object originalBody) {
    contentType = payload.rawContentType();
    body = ((byte[]) payload.rawContent()).clone();
    stringBody = originalBody instanceof String ? (String) originalBody : null;
    status = payload.code();
    headers = Collections.unmodifiableMap(new LinkedHashMap<>(payload.headers()));
  }

  /** Creates a fresh payload, including a defensive copy of the body. */
  public CacheResponsePayload toPayload() { return new CacheResponsePayload(contentType, stringBody == null ? body : stringBody, status, headers); }
  /** Returns a fresh 304 payload retaining representation metadata. */
  public CacheResponsePayload notModified() { return new CacheResponsePayload(null, null, 304, headers); }
  /** Returns a named header without regard to case. */
  public String header(String name) {
    return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name)).map(Map.Entry::getValue).findFirst().orElse(null);
  }
}

