/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.migration.diagram.converter.DiagramCheckResult.ElementCheckResult;
import io.camunda.migration.diagram.converter.expression.ExpressionTransformationResult;
import io.camunda.migration.diagram.converter.expression.ExpressionUsage;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Tests for the element-id lookup index of {@link DiagramCheckResult} (see issue #3695). The index
 * is built lazily and must stay consistent with the results list under appends, replacements,
 * removals, and duplicate ids.
 */
public class DiagramCheckResultTest {

  private static ElementCheckResult result(String elementId) {
    ElementCheckResult result = new ElementCheckResult();
    result.setElementId(elementId);
    return result;
  }

  private static ExpressionUsage expressionUsage(String elementId, String expression, String c8) {
    return new ExpressionUsage(
        elementId,
        new ExpressionTransformationResult(null, expression, expression, false, false),
        c8);
  }

  @Test
  void shouldReturnNullForUnknownOrNullId() {
    DiagramCheckResult checkResult = new DiagramCheckResult();
    checkResult.getResults().add(result("a"));

    assertThat(checkResult.getResult("missing")).isNull();
    assertThat(checkResult.getResult(null)).isNull();
  }

  @Test
  void shouldIndexResultsAppendedAfterLookup() {
    DiagramCheckResult checkResult = new DiagramCheckResult();
    ElementCheckResult first = result("a");
    checkResult.getResults().add(first);

    // populate the index
    assertThat(checkResult.getResult("a")).isSameAs(first);

    // appends after the lookup must be indexed incrementally
    ElementCheckResult second = result("b");
    checkResult.getResults().add(second);
    assertThat(checkResult.getResult("b")).isSameAs(second);
    assertThat(checkResult.getResult("a")).isSameAs(first);
  }

  @Test
  void shouldReturnFirstMatchForDuplicateIds() {
    DiagramCheckResult checkResult = new DiagramCheckResult();
    ElementCheckResult first = result("dup");
    ElementCheckResult second = result("dup");
    checkResult.getResults().add(first);
    checkResult.getResults().add(second);

    assertThat(checkResult.getResult("dup")).isSameAs(first);
  }

  @Test
  void shouldIgnoreResultsWithoutElementId() {
    DiagramCheckResult checkResult = new DiagramCheckResult();
    checkResult.getResults().add(result(null));

    assertThat(checkResult.getResult(null)).isNull();
    assertThat(checkResult.getResult("a")).isNull();
  }

  @Test
  void shouldReindexAfterClearAndAppend() {
    DiagramCheckResult checkResult = new DiagramCheckResult();
    ElementCheckResult removed = result("a");
    checkResult.getResults().add(removed);

    // populate the index
    assertThat(checkResult.getResult("a")).isSameAs(removed);

    // clear + append keeps the list size unchanged, but the index must not go stale
    checkResult.getResults().clear();
    ElementCheckResult added = result("b");
    checkResult.getResults().add(added);

    assertThat(checkResult.getResult("a")).isNull();
    assertThat(checkResult.getResult("b")).isSameAs(added);
  }

  @Test
  void shouldReindexAfterRemoval() {
    DiagramCheckResult checkResult = new DiagramCheckResult();
    ElementCheckResult removed = result("a");
    ElementCheckResult kept = result("b");
    checkResult.getResults().add(removed);
    checkResult.getResults().add(kept);

    // populate the index
    assertThat(checkResult.getResult("a")).isSameAs(removed);

    checkResult.getResults().remove(0);

    assertThat(checkResult.getResult("a")).isNull();
    assertThat(checkResult.getResult("b")).isSameAs(kept);
  }

  @Test
  void shouldReindexAfterInPlaceReplacement() {
    DiagramCheckResult checkResult = new DiagramCheckResult();
    ElementCheckResult replaced = result("a");
    checkResult.getResults().add(replaced);

    // populate the index
    assertThat(checkResult.getResult("a")).isSameAs(replaced);

    ElementCheckResult replacement = result("b");
    checkResult.getResults().set(0, replacement);

    assertThat(checkResult.getResult("a")).isNull();
    assertThat(checkResult.getResult("b")).isSameAs(replacement);
  }

  @Test
  void shouldReindexAfterSetResults() {
    DiagramCheckResult checkResult = new DiagramCheckResult();
    checkResult.getResults().add(result("a"));

    // populate the index
    assertThat(checkResult.getResult("a")).isNotNull();

    ElementCheckResult replacement = result("b");
    checkResult.setResults(new ArrayList<>(List.of(replacement)));

    assertThat(checkResult.getResult("a")).isNull();
    assertThat(checkResult.getResult("b")).isSameAs(replacement);
  }

  @Test
  void shouldReindexWhenListIsReplacedWithSameInstance() {
    DiagramCheckResult checkResult = new DiagramCheckResult();
    ElementCheckResult removed = result("a");
    checkResult.getResults().add(removed);

    // populate the index
    assertThat(checkResult.getResult("a")).isSameAs(removed);

    List<ElementCheckResult> sameInstance = checkResult.getResults();
    sameInstance.clear();
    ElementCheckResult added = result("b");
    sameInstance.add(added);
    checkResult.setResults(sameInstance);

    assertThat(checkResult.getResult("a")).isNull();
    assertThat(checkResult.getResult("b")).isSameAs(added);
  }

  @Test
  void shouldNotTrackMutationsOfListRetainedByCallerAfterSetResults() {
    DiagramCheckResult checkResult = new DiagramCheckResult();
    ElementCheckResult original = result("a");
    List<ElementCheckResult> supplied = new ArrayList<>(List.of(original));
    checkResult.setResults(supplied);

    // populate the index
    assertThat(checkResult.getResult("a")).isSameAs(original);

    // mutating the caller-retained list must not leak into the check result
    ElementCheckResult replacement = result("b");
    supplied.set(0, replacement);

    assertThat(checkResult.getResult("a")).isSameAs(original);
    assertThat(checkResult.getResult("b")).isNull();
    assertThat(checkResult.getResults()).containsExactly(original);
  }

  @Test
  void shouldReindexAfterIndexedResultIsRenamed() {
    DiagramCheckResult checkResult = new DiagramCheckResult();
    ElementCheckResult renamed = result("a");
    checkResult.getResults().add(renamed);

    // populate the index
    assertThat(checkResult.getResult("a")).isSameAs(renamed);

    renamed.setElementId("b");

    assertThat(checkResult.getResult("a")).isNull();
    assertThat(checkResult.getResult("b")).isSameAs(renamed);
  }

  @Test
  void shouldIndexIdAssignedAfterLookup() {
    DiagramCheckResult checkResult = new DiagramCheckResult();
    ElementCheckResult unnamed = result(null);
    checkResult.getResults().add(unnamed);

    // populate the index while the result has no id
    assertThat(checkResult.getResult("a")).isNull();

    unnamed.setElementId("a");

    assertThat(checkResult.getResult("a")).isSameAs(unnamed);
  }

  @Test
  void shouldReturnNextDuplicateAfterFirstIsRenamed() {
    DiagramCheckResult checkResult = new DiagramCheckResult();
    ElementCheckResult first = result("dup");
    ElementCheckResult second = result("dup");
    checkResult.getResults().add(first);
    checkResult.getResults().add(second);

    // populate the index
    assertThat(checkResult.getResult("dup")).isSameAs(first);

    first.setElementId("other");

    assertThat(checkResult.getResult("dup")).isSameAs(second);
    assertThat(checkResult.getResult("other")).isSameAs(first);
  }

  @Test
  void shouldNotRebuildIndexWhenResultOfAnotherCheckIsRenamed() {
    DiagramCheckResult renaming = new DiagramCheckResult();
    ElementCheckResult renamed = result("r");
    renaming.getResults().add(renamed);
    DiagramCheckResult unrelated = new DiagramCheckResult();
    unrelated.getResults().add(result("a"));
    renaming.getResult("r");
    unrelated.getResult("a");
    int builds = unrelated.indexBuilds();

    for (int i = 0; i < 10; i++) {
      renamed.setElementId("r" + i);
      assertThat(unrelated.getResult("a")).isNotNull();
    }

    assertThat(unrelated.indexBuilds()).isEqualTo(builds);
    assertThat(renaming.getResult("r9")).isSameAs(renamed);
  }

  @Test
  void shouldReindexEveryCheckContainingRenamedSharedResult() {
    ElementCheckResult shared = result("a");
    DiagramCheckResult first = new DiagramCheckResult();
    DiagramCheckResult second = new DiagramCheckResult();
    first.getResults().add(shared);
    second.getResults().add(shared);
    first.getResult("a");
    second.getResult("a");

    shared.setElementId("b");

    assertThat(first.getResult("b")).isSameAs(shared);
    assertThat(second.getResult("b")).isSameAs(shared);
    assertThat(first.getResult("a")).isNull();
    assertThat(second.getResult("a")).isNull();
  }

  @Test
  void shouldNotRebuildIndexWhenRemovedResultIsRenamed() {
    DiagramCheckResult checkResult = new DiagramCheckResult();
    ElementCheckResult removed = result("r");
    checkResult.getResults().add(removed);
    checkResult.getResults().add(result("a"));
    checkResult.getResult("a");
    checkResult.getResults().remove(removed);
    checkResult.getResult("a");
    int builds = checkResult.indexBuilds();

    for (int i = 0; i < 10; i++) {
      removed.setElementId("r" + i);
      assertThat(checkResult.getResult("a")).isNotNull();
    }

    assertThat(checkResult.indexBuilds()).isEqualTo(builds);
  }

  @Test
  void shouldNotRebuildIndexWhenResultOfReplacedListIsRenamed() {
    DiagramCheckResult checkResult = new DiagramCheckResult();
    ElementCheckResult replaced = result("r");
    checkResult.getResults().add(replaced);
    checkResult.getResult("r");
    checkResult.setResults(List.of(result("a")));
    checkResult.getResult("a");
    int builds = checkResult.indexBuilds();

    for (int i = 0; i < 10; i++) {
      replaced.setElementId("r" + i);
      assertThat(checkResult.getResult("a")).isNotNull();
    }

    assertThat(checkResult.indexBuilds()).isEqualTo(builds);
    assertThat(checkResult.getResult("r9")).isNull();
  }

  @Test
  void shouldMarkOnlyMatchingExpressionUsageAsManual() {
    DiagramCheckResult checkResult = new DiagramCheckResult();
    ExpressionUsage otherElement = expressionUsage("other", "${value}", "=value");
    ExpressionUsage otherExpression = expressionUsage("target", "${other}", "=other");
    ExpressionUsage target = expressionUsage("target", "${value}", "=value");
    checkResult.addExpression(otherElement);
    checkResult.addExpression(otherExpression);
    checkResult.addExpression(target);

    checkResult.markExpressionManualTranslation("target", "${value}");

    assertThat(checkResult.getExpressions())
        .containsExactly(
            otherElement,
            otherExpression,
            new ExpressionUsage("target", target.transformation(), null));
  }

  @Test
  void shouldMarkNextMatchingExportWhenEarlierUsageIsAlreadyManual() {
    DiagramCheckResult checkResult = new DiagramCheckResult();
    ExpressionUsage alreadyManual = expressionUsage("target", "${value}", null);
    ExpressionUsage export = expressionUsage("target", "${value}", "=value");
    checkResult.addExpression(alreadyManual);
    checkResult.addExpression(export);

    checkResult.markExpressionManualTranslation("target", "${value}");

    assertThat(checkResult.getExpressions())
        .containsExactly(
            alreadyManual, new ExpressionUsage("target", export.transformation(), null));
  }
}
