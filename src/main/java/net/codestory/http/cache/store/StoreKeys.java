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
package net.codestory.http.cache.store;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Objects;
import net.codestory.http.cache.serializer.CacheSerializer;

/** Generates opaque storage names; callers must provide a stable key serializer. */
final class StoreKeys {
  private StoreKeys() { }
  static String hashKey(CacheSerializer serializer, Object key) {
    return hash(serializer.serialize(Objects.requireNonNull(key, "key")));
  }
  static String hashName(String name) {
    Objects.requireNonNull(name, "namespace");
    if (name.isEmpty()) throw new IllegalArgumentException("namespace must not be empty");
    return hash(name.getBytes(StandardCharsets.UTF_8));
  }
  private static String hash(byte[] bytes) {
    try {
      byte[] digest = MessageDigest.getInstance("SHA-256").digest(bytes);
      StringBuilder result = new StringBuilder(digest.length * 2);
      for (byte b : digest) result.append(Character.forDigit((b >>> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
      return result.toString();
    } catch (NoSuchAlgorithmException e) { throw new IllegalStateException("SHA-256 unavailable", e); }
  }
}

