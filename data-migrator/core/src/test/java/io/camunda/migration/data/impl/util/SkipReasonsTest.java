/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class SkipReasonsTest {

  @Test
  void shouldJoinDistinctReasonsInInsertionOrder() {
    // given
    SkipReasons skipReasons = new SkipReasons();

    // when
    skipReasons.add("B");
    skipReasons.add("A");
    skipReasons.add("B");
    skipReasons.add(" ");
    skipReasons.add(null);
    skipReasons.addIf(false, "C");
    skipReasons.addIf(true, "D");

    // then
    assertThat(skipReasons.join()).isEqualTo("B; A; D");
  }

  @Test
  void shouldReturnNullWhenNoReasons() {
    assertThat(new SkipReasons().join()).isNull();
  }

  @Test
  void shouldTruncateByUtf8BytesWithoutSplittingCharacters() {
    // given
    String skipReason = "ä".repeat(10);

    // when
    String truncated = SkipReasons.truncate(skipReason, 10);

    // then
    assertThat(truncated).isEqualTo("äää" + SkipReasons.TRUNCATION_SUFFIX);
    assertThat(truncated.getBytes(StandardCharsets.UTF_8)).hasSizeLessThanOrEqualTo(10);
  }

  @Test
  void shouldNotTruncateWhenWithinLimit() {
    assertThat(SkipReasons.truncate("äää", 6)).isEqualTo("äää");
  }
}
