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

import java.time.Duration;
import java.util.Objects;

/** Immutable settings for an in-memory cache. TTL is measured from each put. */
public final class CacheConfiguration {
  private final Duration ttl;
  private final int maxSize;

  private CacheConfiguration(Builder builder) {
    ttl = builder.ttl;
    maxSize = builder.maxSize;
  }

  /** Creates a builder with a ten minute TTL and a maximum of 1000 entries. */
  public static Builder builder() { return new Builder(); }

  /** Returns the time to live; zero means entries do not expire. */
  public Duration getTtl() { return ttl; }

  /** Returns the maximum number of entries. */
  public int getMaxSize() { return maxSize; }

  /** Builds cache settings; eviction uses least recently used order. */
  public static final class Builder {
    private Duration ttl = Duration.ofMinutes(10);
    private int maxSize = 1000;

    private Builder() { }

    /** Sets the entry TTL; zero disables expiration. */
    public Builder ttl(Duration ttl) {
      Objects.requireNonNull(ttl, "ttl");
      if (ttl.isNegative()) throw new IllegalArgumentException("ttl must not be negative");
      try { ttl.toNanos(); } catch (ArithmeticException e) {
        throw new IllegalArgumentException("ttl is too large", e);
      }
      this.ttl = ttl;
      return this;
    }

    /** Sets the default TTL, equivalent to {@link #ttl(Duration)}. */
    public Builder defaultTtl(Duration ttl) { return ttl(ttl); }

    /** Sets the maximum entry count, which must be positive. */
    public Builder maxSize(int maxSize) {
      if (maxSize <= 0) throw new IllegalArgumentException("maxSize must be positive");
      this.maxSize = maxSize;
      return this;
    }

    /** Returns an immutable configuration. */
    public CacheConfiguration build() { return new CacheConfiguration(this); }
  }
}
