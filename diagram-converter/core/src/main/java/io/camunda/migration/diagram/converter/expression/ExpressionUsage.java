/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.expression;

/**
 * A Camunda 7 expression found on a diagram element during conversion.
 *
 * @param elementId the id of the diagram element that holds the expression
 * @param transformation the transformation that was applied to the expression
 * @param camunda8Expression the exported Camunda 8 expression in its BPMN form (with a leading
 *     {@code =}), so the same value can be fed back for BPMN and DMN usages; {@code null} if it
 *     must be translated manually
 */
public record ExpressionUsage(
    String elementId, ExpressionTransformationResult transformation, String camunda8Expression) {}
