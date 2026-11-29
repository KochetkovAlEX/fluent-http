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
package net.codestory.http.cache.annotation;

import java.lang.annotation.Annotation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.codestory.http.cache.Cache;
import net.codestory.http.cache.CacheManager;
import net.codestory.http.cache.key.SimpleKeyGenerator;
import net.codestory.http.cache.key.SpELKeyGenerator;
import net.codestory.http.payload.Payload;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Precomputed annotation metadata and interceptor for an HTTP resource method. */
public final class CacheMethodInterceptor {
  private static final Logger LOG = LoggerFactory.getLogger(CacheMethodInterceptor.class);
  private final Method method;
  private final Supplier<CacheManager> managerSupplier;
  private final String cacheName;
  private final Cacheable cacheable;
  private final CachePut put;
  private final CacheEvict evict;
  private final int[] selected;
  private final SimpleKeyGenerator keys = new SimpleKeyGenerator();
  private final SpELKeyGenerator condition;

  /** Invocation of the original resource method. */
  @FunctionalInterface public interface Invocation {
    /** Calls the resource method. */
    Object proceed() throws InvocationTargetException, IllegalAccessException;
  }

  private CacheMethodInterceptor(Method method, Supplier<CacheManager> managerSupplier,
                                 Cacheable cacheable, CachePut put, CacheEvict evict) {
    this.method = method;
    this.managerSupplier = managerSupplier;
    this.cacheable = cacheable;
    this.put = put;
    this.evict = evict;
    cacheName = cacheable != null ? cacheable.value() : put != null ? put.value() : evict.value();
    if (cacheName == null || cacheName.trim().isEmpty()) throw new IllegalArgumentException("Cache name must not be blank: " + method);
    List<Integer> indices = new ArrayList<>();
    Annotation[][] annotations = method.getParameterAnnotations();
    for (int i = 0; i < annotations.length; i++) {
      for (Annotation annotation : annotations[i]) if (annotation.annotationType() == CacheKey.class) indices.add(i);
    }
    if (indices.isEmpty()) for (int i = 0; i < annotations.length; i++) indices.add(i);
    selected = indices.stream().mapToInt(Integer::intValue).toArray();
    CacheCondition annotation = method.getAnnotation(CacheCondition.class);
    condition = annotation == null ? null : new SpELKeyGenerator(annotation.value());
  }

  /** Parses metadata once; returns null for a method with no cache operation. */
  public static CacheMethodInterceptor forMethod(Method method, Supplier<CacheManager> managerSupplier) {
    Objects.requireNonNull(method, "method");
    Objects.requireNonNull(managerSupplier, "managerSupplier");
    Cacheable cacheable = method.getAnnotation(Cacheable.class);
    CachePut put = method.getAnnotation(CachePut.class);
    CacheEvict evict = method.getAnnotation(CacheEvict.class);
    int count = (cacheable == null ? 0 : 1) + (put == null ? 0 : 1) + (evict == null ? 0 : 1);
    if (count == 0) return null;
    if (count != 1) throw new IllegalArgumentException("A resource method must declare only one cache operation: " + method);
    return new CacheMethodInterceptor(method, managerSupplier, cacheable, put, evict);
  }

  /** Indicates that the condition must be evaluated on every request. */
  public boolean hasCondition() { return condition != null; }

  /** Invokes or serves an annotated method according to its cache policy. */
  public Object invoke(Object[] arguments, Invocation invocation) throws InvocationTargetException, IllegalAccessException {
    CacheManager manager = managerSupplier.get();
    if (manager == null || !conditionMatches(arguments)) return invocation.proceed();
    Cache<Object> cache = manager.getCache(cacheName);
    Object lock = manager.operationLock(cacheName);
    Object key = evict != null && evict.allEntries() ? null : key(arguments);
    synchronized (lock) {
      if (cacheable != null) {
        Object hit = read(cache, key);
        if (hit != null) {
          Object result = copyPayload(hit);
          return CompletableFuture.class.isAssignableFrom(method.getReturnType()) ? CompletableFuture.completedFuture(result) : result;
        }
      }
      if (evict != null && evict.beforeInvocation()) mutate(manager, cache, key, null);
      Object result = invocation.proceed();
      long version = manager.mutationVersion(cacheName);
      if (result instanceof CompletableFuture<?>) {
        return ((CompletableFuture<?>) result).thenApply(value -> {
          synchronized (lock) {
            if (cacheable != null && version == manager.mutationVersion(cacheName)) write(cache, key, value);
            if ((put != null || (evict != null && !evict.beforeInvocation())) && successful(value)) {
              mutate(manager, cache, key, value);
            }
          }
          return value;
        });
      }
      if (cacheable != null) write(cache, key, result);
      else if ((put != null || !evict.beforeInvocation()) && successful(result)) mutate(manager, cache, key, result);
      return result;
    }
  }

  private boolean conditionMatches(Object[] arguments) {
    if (condition == null) return true;
    Object value = condition.generate(method, arguments);
    if (!(value instanceof Boolean)) throw new IllegalArgumentException("Cache condition must return boolean: " + method);
    return (Boolean) value;
  }

  private Object key(Object[] arguments) {
    Object[] values = new Object[selected.length];
    for (int i = 0; i < selected.length; i++) values[i] = arguments[selected[i]];
    if (values.length == 1 && values[0] != null && !values[0].getClass().isArray()) return values[0];
    return keys.generate(method, values);
  }

  private boolean successful(Object value) { return !(value instanceof Payload) || !((Payload) value).isError(); }
  private Object copyPayload(Object value) { return value instanceof Payload ? new Payload(value) : value; }

  private Object read(Cache<Object> cache, Object key) {
    try { return cache.get(key); }
    catch (RuntimeException e) { LOG.warn("Method cache read failed; invoking resource", e); return null; }
  }

  private void write(Cache<Object> cache, Object key, Object value) {
    if (value == null || !successful(value)) return;
    try { cache.put(key, copyPayload(value)); }
    catch (RuntimeException e) { LOG.warn("Method cache write failed", e); }
  }

  private void mutate(CacheManager manager, Cache<Object> cache, Object key, Object result) {
    // Advance the local generation even if the external store is unavailable.
    manager.cacheMutated(cacheName);
    try {
      if (evict != null) {
        if (evict.allEntries()) cache.clear(); else cache.evict(key);
      } else if (result == null) cache.evict(key);
      else cache.put(key, copyPayload(result));
    } catch (RuntimeException e) { LOG.warn("Method cache mutation failed", e); }
  }
}

