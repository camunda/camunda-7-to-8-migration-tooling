/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class DiagramCheckContextTest {
  private static final Object KEY = new Object();

  @Test
  void computesCheckScopedValueOncePerCheck() {
    DiagramCheckContext context = new DiagramCheckContext();
    AtomicInteger computations = new AtomicInteger();

    String first = context.computeIfAbsent(KEY, () -> "value-" + computations.incrementAndGet());
    String second = context.computeIfAbsent(KEY, () -> "value-" + computations.incrementAndGet());

    assertThat(first).isEqualTo("value-1").isSameAs(second);
    assertThat(computations).hasValue(1);
  }

  @Test
  void doesNotShareCheckScopedValuesBetweenChecks() {
    String first = new DiagramCheckContext().computeIfAbsent(KEY, () -> "first");
    String second = new DiagramCheckContext().computeIfAbsent(KEY, () -> "second");

    assertThat(first).isEqualTo("first");
    assertThat(second).isEqualTo("second");
  }
}
