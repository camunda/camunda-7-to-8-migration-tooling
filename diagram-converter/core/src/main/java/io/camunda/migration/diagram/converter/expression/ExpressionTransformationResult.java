/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.expression;

/**
 * Result of transforming a Camunda 7 expression.
 *
 * @param mapped whether the result was taken from a user-provided expression mapping instead of the
 *     automatic transformation
 */
public record ExpressionTransformationResult(
    String context,
    String juelExpression,
    String result,
    Boolean hasMethodInvocation,
    Boolean hasExecutionOnly,
    boolean mapped) {

  public ExpressionTransformationResult(
      String context,
      String juelExpression,
      String result,
      Boolean hasMethodInvocation,
      Boolean hasExecutionOnly) {
    this(context, juelExpression, result, hasMethodInvocation, hasExecutionOnly, false);
  }

  public boolean isExpressionValue() {
    return (result != null && result.startsWith("="))
        || Boolean.TRUE.equals(hasMethodInvocation)
        || Boolean.TRUE.equals(hasExecutionOnly);
  }
}
