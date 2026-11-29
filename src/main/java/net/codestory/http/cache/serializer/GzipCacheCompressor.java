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
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/** GZIP compression using the JDK. */
public final class GzipCacheCompressor implements CacheCompressor {
  @Override public String id() { return "gzip"; }
  @Override public byte[] compress(byte[] data) {
    Objects.requireNonNull(data, "data");
    try (ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
      try (GZIPOutputStream out = new GZIPOutputStream(bytes)) { out.write(data); }
      return bytes.toByteArray();
    } catch (IOException e) { throw new CacheSerializationException("GZIP compression failed", e); }
  }
  @Override public byte[] decompress(byte[] data, int maxBytes) {
    Objects.requireNonNull(data, "data");
    if (maxBytes < 0) throw new IllegalArgumentException("maxBytes must not be negative");
    try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(data));
         ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      byte[] buffer = new byte[4096];
      int count;
      while ((count = in.read(buffer)) != -1) {
        if (count > maxBytes - out.size()) throw new CacheSerializationException("Uncompressed data exceeds limit");
        out.write(buffer, 0, count);
      }
      return out.toByteArray();
    } catch (IOException e) { throw new CacheSerializationException("GZIP decompression failed", e); }
  }
}

