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
package net.codestory.http.cache;

import java.io.Serializable;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.*;
import net.codestory.http.cache.key.*;
import net.codestory.http.cache.serializer.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class CacheCodecTest {
  public static class Product implements Serializable {
    private static final long serialVersionUID = 1L;
    public String id;
    public int quantity;
    public Product() { }
    Product(String id, int quantity) { this.id = id; this.quantity = quantity; }
    public String getId() { return id; }
    @Override public boolean equals(Object other) {
      if (!(other instanceof Product)) return false;
      Product p = (Product) other;
      return Objects.equals(id, p.id) && quantity == p.quantity;
    }
    @Override public int hashCode() { return Objects.hash(id, quantity); }
  }

  public void sample(Product product, int quantity) { }

  @Test public void every_serializer_and_compression_combination_round_trips_and_versions() {
    Product product = new Product("item-42", 7);
    CacheSerializer[] serializers = { new JavaCacheSerializer(), new JsonCacheSerializer(), new KryoCacheSerializer() };
    CacheCompressor[] compressors = { new NoCacheCompressor(), new GzipCacheCompressor(), new SnappyCacheCompressor() };
    for (CacheSerializer serializer : serializers) {
      for (CacheCompressor compressor : compressors) {
        VersionedCacheCodec codec = new VersionedCacheCodec("v1", serializer, compressor, 4096);
        byte[] bytes = codec.encode(product);
        assertEquals(product, codec.decode(bytes, Product.class).get());
        assertFalse(new VersionedCacheCodec("v2", serializer, compressor, 4096).decode(bytes, Product.class).isPresent());
        assertThrows(CacheSerializationException.class,
            () -> new VersionedCacheCodec("v1", serializer, compressor, 1).decode(bytes, Product.class));
      }
    }
  }

  @Test public void rejects_invalid_truncated_wrong_codec_and_oversized_payloads() {
    CacheSerializer json = new JsonCacheSerializer();
    VersionedCacheCodec codec = new VersionedCacheCodec("1", json, new GzipCacheCompressor(), 100);
    byte[] encoded = codec.encode(new Product("a", 1));
    assertThrows(CacheSerializationException.class, () -> codec.decode(new byte[] { 1, 2 }, Product.class));
    assertThrows(CacheSerializationException.class, () -> codec.decode(Arrays.copyOf(encoded, encoded.length - 1), Product.class));
    assertThrows(CacheSerializationException.class, () -> new VersionedCacheCodec("1", json, new NoCacheCompressor(), 100).decode(encoded, Product.class));
    assertThrows(CacheSerializationException.class, () -> new VersionedCacheCodec("1", new JavaCacheSerializer(), new GzipCacheCompressor(), 100).decode(encoded, Product.class));
    assertThrows(CacheSerializationException.class, () -> new VersionedCacheCodec("1", json, new GzipCacheCompressor(), 1).encode(new Product("a", 1)));
    assertThrows(CacheSerializationException.class, () -> json.deserialize(new byte[] { 1, 2 }, Product.class));
    assertThrows(CacheSerializationException.class, () -> new JavaCacheSerializer().serialize(new Object()));
    assertThrows(CacheSerializationException.class, () -> new JavaCacheSerializer().deserialize(new byte[] { 1 }, Product.class));
    assertThrows(CacheSerializationException.class, () -> new KryoCacheSerializer().deserialize(new byte[0], Product.class));
    assertThrows(IllegalArgumentException.class, () -> new VersionedCacheCodec("", json, new NoCacheCompressor(), 10));
  }

  @Test public void compressors_enforce_size_limit_and_reject_corruption() {
    byte[] bytes = new byte[2000];
    Arrays.fill(bytes, (byte) 3);
    for (CacheCompressor compressor : Arrays.asList(new NoCacheCompressor(), new GzipCacheCompressor(), new SnappyCacheCompressor())) {
      byte[] compressed = compressor.compress(bytes);
      assertArrayEquals(bytes, compressor.decompress(compressed, bytes.length));
      assertThrows(CacheSerializationException.class, () -> compressor.decompress(compressed, bytes.length - 1));
    }
    assertThrows(CacheSerializationException.class, () -> new GzipCacheCompressor().decompress(new byte[] { 1, 2 }, 100));
    assertThrows(CacheSerializationException.class, () -> new SnappyCacheCompressor().decompress(new byte[] { 1, 2 }, 100));
  }

  @Test public void simple_keys_use_deep_array_equality_and_copy_arrays() throws Exception {
    Method method = getClass().getMethod("sample", Product.class, int.class);
    SimpleKeyGenerator generator = new SimpleKeyGenerator();
    int[] mutable = { 1, 2 };
    Object first = generator.generate(method, "id", new Object[] { mutable }, null);
    Object same = generator.generate(method, "id", new Object[] { new int[] { 1, 2 } }, null);
    assertEquals(first, same);
    assertEquals(first.hashCode(), same.hashCode());
    mutable[0] = 99;
    assertEquals(first, same);
    assertNotEquals(first, generator.generate(method, "id", new Object[] { mutable }, null));
    assertNotEquals(generator.generate(method, "a", "bc"), generator.generate(method, "ab", "c"));
  }

  @Test public void spel_keys_use_positional_parameters_and_restricted_context() throws Exception {
    Method method = getClass().getMethod("sample", Product.class, int.class);
    Product product = new Product("abc", 4);
    assertEquals("abc-4", new SpELKeyGenerator("#p0.id + '-' + #a1").generate(method, product, 4));
    assertThrows(IllegalArgumentException.class, () -> new SpELKeyGenerator("#p0").generate(method, product));
    assertThrows(NullPointerException.class, () -> new SpELKeyGenerator("#p0").generate(method, null, 1));
    assertThrows(RuntimeException.class, () -> new SpELKeyGenerator("T(java.lang.System).getProperty('user.home')").generate(method, product, 1));
    assertThrows(RuntimeException.class, () -> new SpELKeyGenerator("#p0.toString()").generate(method, product, 1));
  }

  @Test public void codecs_are_safe_to_use_from_multiple_threads() throws Exception {
    for (CacheSerializer serializer : Arrays.asList(new JavaCacheSerializer(), new JsonCacheSerializer(), new KryoCacheSerializer())) {
      VersionedCacheCodec codec = new VersionedCacheCodec("v", serializer, new SnappyCacheCompressor(), 4096);
      ExecutorService executor = Executors.newFixedThreadPool(6);
      CountDownLatch start = new CountDownLatch(1);
      List<Future<?>> futures = new ArrayList<>();
      try {
        for (int i = 0; i < 6; i++) {
          final int n = i;
          futures.add(executor.submit(() -> {
            start.await();
            for (int j = 0; j < 100; j++) {
              Product value = new Product("p" + n, j);
              assertEquals(value, codec.decode(codec.encode(value), Product.class).get());
            }
            return null;
          }));
        }
        start.countDown();
        for (Future<?> future : futures) future.get(30, TimeUnit.SECONDS);
      } finally { executor.shutdownNow(); }
    }
  }
}

