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
package net.codestory.http.cache.key;

import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.io.Serializable;
import java.util.Arrays;
import java.util.Objects;

/** Generates compound keys using deep equality for array arguments. */
public final class SimpleKeyGenerator implements KeyGenerator {
  /** Generates a key from all provided arguments. The method is not part of the key. */
  @Override public Object generate(Method method, Object... arguments) {
    Objects.requireNonNull(method, "method");
    return new SimpleKey(Objects.requireNonNull(arguments, "arguments"));
  }

  /** Immutable snapshot of array structure; non-array values must themselves be immutable. */
  public static final class SimpleKey implements Serializable {
    private static final long serialVersionUID = 1L;
    private final Object[] values;
    private SimpleKey(Object[] values) { this.values = (Object[]) copy(values); }
    private static Object copy(Object value) {
      if (value == null || !value.getClass().isArray()) return value;
      int length = Array.getLength(value);
      Object result = Array.newInstance(value.getClass().getComponentType(), length);
      if (value.getClass().getComponentType().isPrimitive()) {
        System.arraycopy(value, 0, result, 0, length);
      } else {
        for (int i = 0; i < length; i++) Array.set(result, i, copy(Array.get(value, i)));
      }
      return result;
    }
    @Override public boolean equals(Object other) {
      return other instanceof SimpleKey && Arrays.deepEquals(values, ((SimpleKey) other).values);
    }
    @Override public int hashCode() { return Arrays.deepHashCode(values); }
    @Override public String toString() { return Arrays.deepToString(values); }
  }
}

