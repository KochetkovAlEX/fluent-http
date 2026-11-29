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
package net.codestory.http.cache.serializer;

import java.io.IOException;
import java.util.Objects;
import com.fasterxml.jackson.databind.ObjectMapper;

/** JSON serialization with an explicit target type and no default polymorphic typing. */
public final class JsonCacheSerializer implements CacheSerializer {
  private final ObjectMapper mapper;
  /** Creates a serializer with a default Jackson mapper. */
  public JsonCacheSerializer() { this(new ObjectMapper()); }
  /** Copies the supplied mapper so later external changes do not affect this serializer. */
  public JsonCacheSerializer(ObjectMapper mapper) { this.mapper = Objects.requireNonNull(mapper, "mapper").copy(); }
  @Override public String id() { return "json"; }
  @Override public byte[] serialize(Object value) {
    Objects.requireNonNull(value, "value");
    try { return mapper.writeValueAsBytes(value); }
    catch (IOException e) { throw new CacheSerializationException("JSON serialization failed", e); }
  }
  @Override public <T> T deserialize(byte[] data, Class<T> type) {
    Objects.requireNonNull(data, "data");
    Objects.requireNonNull(type, "type");
    try { return mapper.readValue(data, type); }
    catch (IOException e) { throw new CacheSerializationException("JSON deserialization failed", e); }
  }
}

