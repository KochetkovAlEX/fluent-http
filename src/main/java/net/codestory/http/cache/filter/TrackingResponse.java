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
package net.codestory.http.cache.filter;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Objects;
import net.codestory.http.Cookie;
import net.codestory.http.Response;

/** Tracks direct response mutations so they are never stored as a partial cached payload. */
public final class TrackingResponse implements Response {
  private final Response delegate;
  private boolean touched;
  /** Wraps the response for the duration of route execution. */
  public TrackingResponse(Response delegate) { this.delegate = Objects.requireNonNull(delegate, "delegate"); }
  /** Returns whether route or filter code accessed or mutated the response directly. */
  public boolean touched() { return touched; }
  @Override public void close() throws IOException { touched = true; delegate.close(); }
  @Override public OutputStream outputStream() throws IOException { touched = true; return delegate.outputStream(); }
  @Override public void setContentLength(long length) { touched = true; delegate.setContentLength(length); }
  @Override public void setHeader(String name, String value) { touched = true; delegate.setHeader(name, value); }
  @Override public void setStatus(int statusCode) { touched = true; delegate.setStatus(statusCode); }
  @Override public void setCookie(Cookie cookie) { touched = true; delegate.setCookie(cookie); }
  @Override public String getHeader(String name) { touched = true; return delegate.getHeader(name); }
  @Override public <T> T unwrap(Class<T> type) { touched = true; return delegate.unwrap(type); }
}

