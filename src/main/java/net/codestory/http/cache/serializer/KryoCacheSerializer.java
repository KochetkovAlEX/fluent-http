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

import java.util.Objects;
import com.esotericsoftware.kryo.kryo5.Kryo;
import com.esotericsoftware.kryo.kryo5.io.Input;
import com.esotericsoftware.kryo.kryo5.io.Output;

/** Kryo serialization with a fresh instance per operation. Only use trusted cache data. */
public final class KryoCacheSerializer implements CacheSerializer {
  private Kryo createKryo() {
    Kryo kryo = new Kryo();
    kryo.setRegistrationRequired(false);
    return kryo;
  }
  @Override public String id() { return "kryo5"; }
  @Override public byte[] serialize(Object value) {
    Objects.requireNonNull(value, "value");
    try (Output out = new Output(4096, -1)) {
      createKryo().writeObject(out, value);
      return out.toBytes();
    } catch (RuntimeException e) { throw new CacheSerializationException("Kryo serialization failed", e); }
  }
  @Override public <T> T deserialize(byte[] data, Class<T> type) {
    Objects.requireNonNull(data, "data");
    Objects.requireNonNull(type, "type");
    try (Input in = new Input(data)) { return createKryo().readObject(in, type); }
    catch (RuntimeException e) { throw new CacheSerializationException("Kryo deserialization failed", e); }
  }
}

