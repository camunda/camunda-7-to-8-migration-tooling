/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.convertible;

import java.util.LinkedHashSet;
import java.util.Set;

public abstract class AbstractDmnConvertible implements Convertible {
  /**
   * Decisions the enclosing decision must require so that rewritten references resolve on Camunda
   * 8. Filled by visitors, applied by a conversion to the enclosing decision element.
   */
  private final Set<String> requirementsToAdd = new LinkedHashSet<>();

  public Set<String> getRequirementsToAdd() {
    return requirementsToAdd;
  }

  public void addRequirementToAdd(String decisionId) {
    requirementsToAdd.add(decisionId);
  }
}
