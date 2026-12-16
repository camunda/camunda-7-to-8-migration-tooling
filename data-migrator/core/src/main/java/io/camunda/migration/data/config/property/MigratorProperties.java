/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.config.property;

import static io.camunda.migration.data.impl.logging.ConfigurationLogs.INVALID_IDENTITY_PROPERTIES_ERROR;

import io.camunda.migration.data.config.property.history.HistoryProperties;
import io.camunda.migration.data.impl.logging.ConfigurationLogs;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.Set;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.Errors;
import org.springframework.validation.Validator;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties for the migrator.
 * <p>
 * Implements {@link Validator} so that Spring Boot validates cross-property constraints while binding and reports
 * violations against the offending configuration property in its startup failure analysis.
 */
@Validated
@ConfigurationProperties(MigratorProperties.PREFIX)
public class MigratorProperties implements Validator {

  public static final int DEFAULT_PAGE_SIZE = 100;
  public static final int DEFAULT_BATCH_SIZE = 100;
  public static final String PREFIX = "camunda.migrator";
  public static final String DEFAULT_JOB_TYPE = "migrator";

  protected Integer pageSize = DEFAULT_PAGE_SIZE;

  /**
   * Maximum number of entities migrated within a single migrator database transaction.
   */
  @Min(1)
  protected int batchSize = DEFAULT_BATCH_SIZE;

  protected String jobType = DEFAULT_JOB_TYPE;
  protected String validationJobType;
  protected Set<String> tenantIds;
  protected boolean saveSkipReason = false;
  protected JoiningParallelGatewayStrategy activeJoiningParallelGatewayStrategy = JoiningParallelGatewayStrategy.SKIP;

  protected Boolean autoDdl;
  protected String tablePrefix;

  protected C7Properties c7;
  protected C8Properties c8;
  protected HistoryProperties history;
  protected IdentityProperties identity = new IdentityProperties();

  protected List<InterceptorConfig> interceptors;

  public int getPageSize() {
    return pageSize;
  }

  public void setPageSize(int pageSize) {
    this.pageSize = pageSize;
  }

  public int getBatchSize() {
    return batchSize;
  }

  public void setBatchSize(int batchSize) {
    this.batchSize = batchSize;
  }

  public C7Properties getC7() {
    return c7;
  }

  public void setC7(C7Properties c7) {
    this.c7 = c7;
  }

  public C8Properties getC8() {
    return c8;
  }

  public void setC8(C8Properties c8) {
    this.c8 = c8;
  }

  public IdentityProperties getIdentity() {
    return identity;
  }

  public void setIdentity(IdentityProperties identity) {
    this.identity = identity;
  }

  public Boolean getAutoDdl() {
    return autoDdl;
  }

  public void setAutoDdl(Boolean autoDdl) {
    this.autoDdl = autoDdl;
  }

  public String getTablePrefix() {
    return tablePrefix;
  }

  public void setTablePrefix(String tablePrefix) {
    this.tablePrefix = tablePrefix;
  }


  public String getJobType() {
    return jobType;
  }

  public void setJobType(String jobType) {
    this.jobType = jobType;
  }

  public String getValidationJobType() {
    return validationJobType;
  }

  public void setValidationJobType(String validationJobType) {
    this.validationJobType = validationJobType;
  }

  public Set<String> getTenantIds() {
    return tenantIds;
  }

  public void setTenantIds(Set<String> tenantIds) {
    this.tenantIds = tenantIds;
  }

  public boolean getSaveSkipReason() {
    return saveSkipReason;
  }

  public void setSaveSkipReason(boolean saveSkipReason) {
    this.saveSkipReason = saveSkipReason;
  }

  public JoiningParallelGatewayStrategy getActiveJoiningParallelGatewayStrategy() {
    return activeJoiningParallelGatewayStrategy;
  }

  public void setActiveJoiningParallelGatewayStrategy(JoiningParallelGatewayStrategy activeJoiningParallelGatewayStrategy) {
    this.activeJoiningParallelGatewayStrategy = activeJoiningParallelGatewayStrategy;
  }

  /**
   * Returns whether process instances with an active joining parallel gateway are migrated without activating the
   * gateway in C8.
   */
  public boolean isMigrateWithoutJoiningParallelGateway() {
    return JoiningParallelGatewayStrategy.MIGRATE_WITHOUT_GATEWAY == activeJoiningParallelGatewayStrategy;
  }

  /**
   * Returns the job type to use for validation purposes.
   * If validation-job-type is defined, it returns that value.
   * Otherwise, it returns the job-type value.
   */
  public String getEffectiveValidationJobType() {
    return validationJobType != null ? validationJobType : jobType;
  }

  /**
   * Returns whether job type validation should be skipped entirely.
   * Returns true if validation-job-type is set to "DISABLED".
   */
  public boolean isJobTypeValidationDisabled() {
    return "DISABLED".equals(validationJobType);
  }

  /**
   * Returns the job type to use for job activation in activateMigratorJobs.
   * This always returns the job-type value.
   */
  public String getJobActivationType() {
    return jobType;
  }

  /**
   * Returns the job type of the migrator execution listener that the auto-deployment adds to BPMN models.
   * This is the validation job type, or the job-type value if job type validation is disabled.
   */
  public String getMigratorListenerJobType() {
    return isJobTypeValidationDisabled() ? jobType : getEffectiveValidationJobType();
  }

  public List<InterceptorConfig> getInterceptors() {
    return interceptors;
  }

  public void setInterceptors(List<InterceptorConfig> interceptors) {
    this.interceptors = interceptors;
  }

  public HistoryProperties getHistory() {
    return history;
  }

  public void setHistory(HistoryProperties history) {
    this.history = history;
  }

  @Override
  public boolean supports(Class<?> clazz) {
    return MigratorProperties.class.isAssignableFrom(clazz);
  }

  @Override
  public void validate(Object target, Errors errors) {
    IdentityProperties identityProperties = ((MigratorProperties) target).getIdentity();
    if (identityProperties != null
        && Boolean.TRUE.equals(identityProperties.getSkipGroups())
        && !Boolean.TRUE.equals(identityProperties.getSkipUsers())) {
      ConfigurationLogs.logInvalidIdentityPropertyCombination();
      errors.rejectValue("identity.skip-groups", "invalidIdentityPropertyCombination", INVALID_IDENTITY_PROPERTIES_ERROR);
    }
  }
}
