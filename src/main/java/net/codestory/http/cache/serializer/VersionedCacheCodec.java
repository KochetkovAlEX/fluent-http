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
import java.util.Optional;

/**
 * Encodes a cache value together with a format version, serializer and compressor identifiers.
 * An application version mismatch is a cache miss. Decode only trusted data.
 */
public final class VersionedCacheCodec {
  private static final int MAGIC = 0x46484348;
  private static final int FORMAT = 1;
  private final String version;
  private final CacheSerializer serializer;
  private final CacheCompressor compressor;
  private final int maxBytes;

  /** Creates a codec with a positive maximum serialized and decompressed value size. */
  public VersionedCacheCodec(String version, CacheSerializer serializer, CacheCompressor compressor, int maxBytes) {
    this.version = Objects.requireNonNull(version, "version");
    if (version.isEmpty()) throw new IllegalArgumentException("version must not be empty");
    this.serializer = Objects.requireNonNull(serializer, "serializer");
    this.compressor = Objects.requireNonNull(compressor, "compressor");
    if (maxBytes <= 0) throw new IllegalArgumentException("maxBytes must be positive");
    this.maxBytes = maxBytes;
  }

  /** Encodes a value using the configured version, serializer and compression. */
  public byte[] encode(Object value) {
    byte[] serialized = serializer.serialize(value);
    if (serialized.length > maxBytes) throw new CacheSerializationException("Serialized value exceeds limit");
    byte[] compressed = compressor.compress(serialized);
    try (ByteArrayOutputStream bytes = new ByteArrayOutputStream(); DataOutputStream out = new DataOutputStream(bytes)) {
      out.writeInt(MAGIC);
      out.writeByte(FORMAT);
      out.writeUTF(version);
      out.writeUTF(serializer.id());
      out.writeUTF(compressor.id());
      out.writeInt(compressed.length);
      out.write(compressed);
      return bytes.toByteArray();
    } catch (IOException e) { throw new CacheSerializationException("Unable to encode cache envelope", e); }
  }

  /** Returns an empty result when the cache version differs; rejects malformed or incompatible data. */
  public <T> Optional<T> decode(byte[] data, Class<T> type) {
    Objects.requireNonNull(data, "data");
    Objects.requireNonNull(type, "type");
    try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(data))) {
      if (in.readInt() != MAGIC || in.readUnsignedByte() != FORMAT) throw new CacheSerializationException("Invalid cache envelope");
      String storedVersion = in.readUTF();
      if (!version.equals(storedVersion)) return Optional.empty();
      if (!serializer.id().equals(in.readUTF()) || !compressor.id().equals(in.readUTF())) {
        throw new CacheSerializationException("Incompatible serializer or compressor");
      }
      int length = in.readInt();
      if (length < 0 || length != in.available()) throw new CacheSerializationException("Invalid cache payload length");
      byte[] payload = new byte[length];
      in.readFully(payload);
      return Optional.of(serializer.deserialize(compressor.decompress(payload, maxBytes), type));
    } catch (IOException e) { throw new CacheSerializationException("Unable to decode cache envelope", e); }
  }
}

