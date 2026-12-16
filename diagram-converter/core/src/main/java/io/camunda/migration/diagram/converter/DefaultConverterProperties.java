/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter;

import io.camunda.migration.diagram.converter.expression.ExpressionMappings;
import java.util.Map;

public class DefaultConverterProperties implements ConverterProperties {
  private String scriptHeader;
  private String resultVariableHeader;
  private String defaultJobType;
  private String scriptJobType;
  private String resourceHeader;
  private String scriptFormatHeader;
  private String platformVersion;
  private String dataMigrationExecutionListenerJobType;

  private Boolean keepJobTypeBlank;
  private Boolean alwaysUseDefaultJobType;
  private Boolean addDataMigrationExecutionListener;
  private Boolean appendDocumentation;
  private Boolean appendDocumentationOnlyTaskAndWarning;
  private Boolean appendElements;
  private Map<String, String> expressionMappings;

  @Override
  public Boolean getAppendDocumentation() {
    return appendDocumentation;
  }

  public void setAppendDocumentation(Boolean appendDocumentation) {
    this.appendDocumentation = appendDocumentation;
  }

  @Override
  public Boolean getAppendDocumentationOnlyTaskAndWarning() {
    return appendDocumentationOnlyTaskAndWarning;
  }

  public void setAppendDocumentationOnlyTaskAndWarning(
      Boolean appendDocumentationOnlyTaskAndWarning) {
    this.appendDocumentationOnlyTaskAndWarning = appendDocumentationOnlyTaskAndWarning;
  }

  @Override
  public String getPlatformVersion() {
    return platformVersion;
  }

  public void setPlatformVersion(String platformVersion) {
    this.platformVersion = platformVersion;
  }

  @Override
  public String getScriptHeader() {
    return scriptHeader;
  }

  public void setScriptHeader(String scriptHeader) {
    this.scriptHeader = scriptHeader;
  }

  @Override
  public String getResultVariableHeader() {
    return resultVariableHeader;
  }

  public void setResultVariableHeader(String resultVariableHeader) {
    this.resultVariableHeader = resultVariableHeader;
  }

  @Override
  public String getDefaultJobType() {
    return defaultJobType;
  }

  public void setDefaultJobType(String defaultJobType) {
    this.defaultJobType = defaultJobType;
  }

  @Override
  public String getScriptJobType() {
    return scriptJobType;
  }

  public void setScriptJobType(String scriptJobType) {
    this.scriptJobType = scriptJobType;
  }

  @Override
  public String getResourceHeader() {
    return resourceHeader;
  }

  public void setResourceHeader(String resourceHeader) {
    this.resourceHeader = resourceHeader;
  }

  @Override
  public String getScriptFormatHeader() {
    return scriptFormatHeader;
  }

  public void setScriptFormatHeader(String scriptFormatHeader) {
    this.scriptFormatHeader = scriptFormatHeader;
  }

  @Override
  public Boolean getAppendElements() {
    return appendElements;
  }

  public void setAppendElements(Boolean appendElements) {
    this.appendElements = appendElements;
  }

  public Boolean getKeepJobTypeBlank() {
    return keepJobTypeBlank;
  }

  public void setKeepJobTypeBlank(Boolean keepJobTypeBlank) {
    this.keepJobTypeBlank = keepJobTypeBlank;
  }

  public Boolean getAlwaysUseDefaultJobType() {
    return alwaysUseDefaultJobType;
  }

  public void setAlwaysUseDefaultJobType(Boolean alwaysUseDefaultJobType) {
    this.alwaysUseDefaultJobType = alwaysUseDefaultJobType;
  }

  public Boolean getAddDataMigrationExecutionListener() {
    return addDataMigrationExecutionListener;
  }

  public void setAddDataMigrationExecutionListener(Boolean addDataMigrationExecutionListener) {
    this.addDataMigrationExecutionListener = addDataMigrationExecutionListener;
  }

  public String getDataMigrationExecutionListenerJobType() {
    return dataMigrationExecutionListenerJobType;
  }

  public void setDataMigrationExecutionListenerJobType(
      String dataMigrationExecutionListenerJobType) {
    this.dataMigrationExecutionListenerJobType = dataMigrationExecutionListenerJobType;
  }

  @Override
  public Map<String, String> getExpressionMappings() {
    return expressionMappings == null ? Map.of() : expressionMappings;
  }

  /**
   * Sets the mappings from Camunda 7 expressions to Camunda 8 expressions. Keys are matched
   * ignoring surrounding whitespace.
   *
   * @throws IllegalArgumentException if two keys differ only in surrounding whitespace but map to
   *     different Camunda 8 expressions
   */
  public void setExpressionMappings(Map<String, String> expressionMappings) {
    this.expressionMappings =
        expressionMappings == null ? null : ExpressionMappings.normalizeKeys(expressionMappings);
  }
}
