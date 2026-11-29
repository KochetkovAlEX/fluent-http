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
package net.codestory.http.cache.statistics;

/** Read-only JMX view over a cache manager. */
public interface CacheMonitorMXBean {
  /** Returns the currently registered cache names. */
  String[] getCacheNames();
  /** Returns the lookup hits of a named cache. */
  long hits(String name);
  /** Returns the lookup misses of a named cache. */
  long misses(String name);
  /** Returns the current live entry count. */
  long size(String name);
  /** Returns the hit rate of a named cache. */
  double hitRate(String name);
}

