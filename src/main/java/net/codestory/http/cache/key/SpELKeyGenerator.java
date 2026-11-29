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

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.Objects;
import org.springframework.expression.Expression;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.SimpleEvaluationContext;

/** Evaluates a read-only SpEL expression with #p0/#a0 and available parameter names. */
public final class SpELKeyGenerator implements KeyGenerator {
  private final Expression expression;

  /** Parses an expression once; Java types, constructors, beans and method calls are disabled. */
  public SpELKeyGenerator(String expression) {
    this.expression = new SpelExpressionParser().parseExpression(Objects.requireNonNull(expression, "expression"));
  }

  /** Evaluates the expression; null results and mismatched argument counts are rejected. */
  @Override public Object generate(Method method, Object... arguments) {
    Objects.requireNonNull(method, "method");
    Objects.requireNonNull(arguments, "arguments");
    Parameter[] parameters = method.getParameters();
    if (parameters.length != arguments.length) throw new IllegalArgumentException("Argument count does not match method");
    SimpleEvaluationContext context = SimpleEvaluationContext.forReadOnlyDataBinding().build();
    for (int i = 0; i < arguments.length; i++) {
      context.setVariable("p" + i, arguments[i]);
      context.setVariable("a" + i, arguments[i]);
      if (parameters[i].isNamePresent()) context.setVariable(parameters[i].getName(), arguments[i]);
    }
    return Objects.requireNonNull(expression.getValue(context), "key expression returned null");
  }
}

