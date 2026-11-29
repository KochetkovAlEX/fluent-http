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

import java.io.*;
import java.util.Objects;

/** Java object serialization. Only deserialize data from a trusted cache. */
public final class JavaCacheSerializer implements CacheSerializer {
  @Override public String id() { return "java"; }
  @Override public byte[] serialize(Object value) {
    Objects.requireNonNull(value, "value");
    try (ByteArrayOutputStream bytes = new ByteArrayOutputStream(); ObjectOutputStream out = new ObjectOutputStream(bytes)) {
      out.writeObject(value);
      out.flush();
      return bytes.toByteArray();
    } catch (IOException e) { throw new CacheSerializationException("Java serialization failed", e); }
  }
  @Override public <T> T deserialize(byte[] data, Class<T> type) {
    Objects.requireNonNull(data, "data");
    Objects.requireNonNull(type, "type");
    try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(data))) {
      return type.cast(in.readObject());
    } catch (IOException | ClassNotFoundException | ClassCastException e) {
      throw new CacheSerializationException("Java deserialization failed", e);
    }
  }
}

