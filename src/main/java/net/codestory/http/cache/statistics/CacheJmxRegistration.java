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

import java.lang.management.ManagementFactory;
import java.util.Objects;
import javax.management.*;
import net.codestory.http.cache.CacheManager;

/** Registers a cache monitor and unregisters it on close. */
public final class CacheJmxRegistration implements AutoCloseable {
  private final MBeanServer server;
  private final ObjectName objectName;
  private boolean closed;

  /** Registers on the platform MBean server under the supplied unique name. */
  public CacheJmxRegistration(CacheManager manager, String name) throws JMException {
    this(ManagementFactory.getPlatformMBeanServer(), manager, name);
  }

  /** Registers on a supplied MBean server under the supplied unique name. */
  public CacheJmxRegistration(MBeanServer server, CacheManager manager, String name) throws JMException {
    this.server = Objects.requireNonNull(server, "server");
    Objects.requireNonNull(name, "name");
    if (name.trim().isEmpty()) throw new IllegalArgumentException("name must not be blank");
    objectName = new ObjectName("net.codestory.http.cache:type=CacheManager,name=" + ObjectName.quote(name));
    server.registerMBean(new StandardMBean(new CacheMonitor(manager), CacheMonitorMXBean.class, true), objectName);
  }

  /** Returns the name used for registration. */
  public ObjectName getObjectName() { return objectName; }

  /** Unregisters this monitor; repeated calls are harmless. */
  @Override public synchronized void close() throws JMException {
    if (!closed) {
      try { server.unregisterMBean(objectName); }
      catch (InstanceNotFoundException ignored) { /* Already removed externally. */ }
      closed = true;
    }
  }
}

