/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter;

import java.util.Map;

public interface ConverterProperties {

  String getScriptHeader();

  String getResultVariableHeader();

  String getDefaultJobType();

  String getScriptJobType();

  String getResourceHeader();

  String getScriptFormatHeader();

  String getPlatformVersion();

  Boolean getAppendDocumentation();

  /**
   * Returns whether only TASK and WARNING messages should be appended to BPMN element
   * documentation.
   *
   * @return {@code true} when documentation should contain only TASK and WARNING messages
   */
  default Boolean getAppendDocumentationOnlyTaskAndWarning() {
    return false;
  }

  Boolean getKeepJobTypeBlank();

  Boolean getAlwaysUseDefaultJobType();

  Boolean getAppendElements();

  Boolean getAddDataMigrationExecutionListener();

  String getDataMigrationExecutionListenerJobType();

  /**
   * Returns user-provided mappings from Camunda 7 expressions to Camunda 8 expressions. When an
   * expression found during conversion matches a key (ignoring leading and trailing whitespace),
   * the mapped value is used verbatim instead of the automatic transformation.
   *
   * @return the expression mappings, never {@code null}
   */
  default Map<String, String> getExpressionMappings() {
    return Map.of();
  }
}
