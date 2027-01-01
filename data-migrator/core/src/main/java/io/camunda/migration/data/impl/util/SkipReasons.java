/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl.util;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Collects all reasons why an entity cannot be migrated, so that every validation can run
 * before the entity is skipped instead of stopping at the first failing one.
 * <p>
 * Reasons keep the order in which they were added; duplicates are ignored. The combined
 * representation joins all reasons with {@link #DELIMITER}.
 */
public class SkipReasons {

  public static final String DELIMITER = "; ";
  public static final String TRUNCATION_SUFFIX = "...";

  protected final Set<String> reasons = new LinkedHashSet<>();

  public SkipReasons add(String reason) {
    if (reason != null && !reason.isBlank()) {
      reasons.add(reason);
    }
    return this;
  }

  public SkipReasons addIf(boolean condition, String reason) {
    if (condition) {
      add(reason);
    }
    return this;
  }

  public boolean isEmpty() {
    return reasons.isEmpty();
  }

  public List<String> getAll() {
    return new ArrayList<>(reasons);
  }

  /**
   * @return all collected reasons joined with {@link #DELIMITER}, or {@code null} if there are none
   */
  public String join() {
    return join(reasons);
  }

  public static String join(Iterable<String> reasons) {
    String joined = String.join(DELIMITER, reasons);
    return joined.isEmpty() ? null : joined;
  }

  /**
   * Truncates the given skip reason so that its UTF-8 representation fits into {@code maxBytes},
   * marking a truncation with {@link #TRUNCATION_SUFFIX}.
   */
  public static String truncate(String skipReason, int maxBytes) {
    if (skipReason == null || skipReason.getBytes(StandardCharsets.UTF_8).length <= maxBytes) {
      return skipReason;
    }

    int budget = maxBytes - TRUNCATION_SUFFIX.length();
    int end = 0;
    int bytes = 0;
    while (end < skipReason.length()) {
      int codePoint = skipReason.codePointAt(end);
      int codePointBytes = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8).length;
      if (bytes + codePointBytes > budget) {
        break;
      }
      bytes += codePointBytes;
      end += Character.charCount(codePoint);
    }
    return skipReason.substring(0, end) + TRUNCATION_SUFFIX;
  }

  @Override
  public String toString() {
    return String.valueOf(join());
  }
}
