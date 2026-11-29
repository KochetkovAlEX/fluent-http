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

import java.util.concurrent.atomic.LongAdder;
import java.util.function.LongSupplier;

/** Thread-safe counters for cache lookups and the current number of live entries. */
public final class CacheStatistics {
  private final LongAdder hits = new LongAdder();
  private final LongAdder misses = new LongAdder();
  private final LongSupplier size;

  CacheStatistics(LongSupplier size) { this.size = size; }
  void hit() { hits.increment(); }
  void miss() { misses.increment(); }

  /** Returns the number of successful lookups. */
  public long getHitCount() { return hits.sum(); }
  /** Returns the number of unsuccessful lookups. */
  public long getMissCount() { return misses.sum(); }
  /** Returns the number of unexpired entries. */
  public long getSize() { return size.getAsLong(); }
  /** Returns the proportion of hits, or zero when no lookup has occurred. */
  public double getHitRate() {
    long h = getHitCount();
    long m = getMissCount();
    return h + m == 0 ? 0 : (double) h / (h + m);
  }
  /** Returns the proportion of misses, or zero when no lookup has occurred. */
  public double getMissRate() {
    long h = getHitCount();
    long m = getMissCount();
    return h + m == 0 ? 0 : (double) m / (h + m);
  }
}
