/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.expression;

public record ExpressionTransformationResult(
    String context,
    String juelExpression,
    String result,
    Boolean hasMethodInvocation,
    Boolean hasExecutionOnly,
    Boolean hasUnsupportedSyntax) {

  public ExpressionTransformationResult(
      String context,
      String juelExpression,
      String result,
      Boolean hasMethodInvocation,
      Boolean hasExecutionOnly) {
    this(context, juelExpression, result, hasMethodInvocation, hasExecutionOnly, false);
  }

  /** The result is the unchanged JUEL expression and must be migrated manually. */
  public boolean requiresManualReview() {
    return Boolean.TRUE.equals(hasMethodInvocation)
        || Boolean.TRUE.equals(hasExecutionOnly)
        || Boolean.TRUE.equals(hasUnsupportedSyntax);
  }

  public boolean isExpressionValue() {
    return (result != null && result.startsWith("=")) || requiresManualReview();
  }
}
