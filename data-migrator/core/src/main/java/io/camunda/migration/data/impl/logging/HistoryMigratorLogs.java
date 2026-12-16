/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */

package io.camunda.migration.data.impl.logging;

import static io.camunda.migration.data.constants.MigratorConstants.LEGACY_ID_VAR_NAME;

import io.camunda.migration.data.HistoryMigrator;
import io.camunda.migration.data.impl.history.C7Entity;
import io.camunda.migration.data.impl.history.EntitySkippedException;
import io.camunda.migration.data.impl.persistence.IdKeyMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Centralized logging utility for HistoryMigrator.
 * Contains all log messages and string constants used in HistoryMigrator.
 */
public class HistoryMigratorLogs {

  public static final Logger LOGGER = LoggerFactory.getLogger(HistoryMigrator.class);

  // PartitionSupplier constants
  public static final String PARTITION_COUNT_PROPERTY = "camunda.migrator.history.partition-count";
  public static final String INVALID_PARTITION_COUNT = "Invalid partition count: %d. The property '%s' must be at least 1.";
  public static final String NO_PARTITIONS_AVAILABLE = "No Zeebe partitions available from topology. " +
      "Ensure the Camunda cluster is properly configured and running, or configure '%s' for offline mode.";
  public static final String USING_CONFIGURED_PARTITION_COUNT = "Using configured partition count: {} (partition IDs: {})";
  public static final String FETCHED_PARTITIONS_FROM_TOPOLOGY = "Fetched {} Zeebe partition(s) from topology: {}";

  // Skip reason constants
  public static final String SKIP_REASON_MISSING_ROOT_PROCESS_INSTANCE = "Missing root process instance";
  public static final String SKIP_REASON_MISSING_ROOT_PROCESS_INSTANCE_LEGACY_DATA = "Missing root process instance ID. Was the process instance started before Camunda 7.11?";
  public static final String SKIP_REASON_MISSING_PARENT_PROCESS_INSTANCE = "Missing parent process instance";
  public static final String SKIP_REASON_MISSING_PROCESS_DEFINITION = "Missing process definition";
  public static final String SKIP_REASON_MISSING_PROCESS_INSTANCE = "Missing process instance";
  public static final String SKIP_REASON_BELONGS_TO_SKIPPED_TASK = "Belongs to a skipped task";
  public static final String SKIP_REASON_MISSING_SCOPE_KEY = "Missing scope key";
  public static final String SKIP_REASON_MISSING_FLOW_NODE = "Missing flow node";
  public static final String SKIP_REASON_CANNOT_DETERMINE_FLOW_NODE =
      "Flow node cannot be determined. Possible causes: multi-instance or performed process instance modification.";
  public static final String SKIP_REASON_REQUIRED_FIELD_NULL = "Required field [%s] is null";
  public static final String SKIP_REASON_MISSING_FORM = "Missing form";
  public static final String SKIP_REASON_INTERCEPTOR_FAILED = "Entity interceptor failed";
  public static final String SKIP_REASON_MISSING_PARENT_FLOW_NODE = "Missing parent flow node";
  public static final String SKIP_REASON_MISSING_DECISION_REQUIREMENTS = "Missing decision requirements definition";
  public static final String SKIP_REASON_MISSING_DECISION_DEFINITION = "Missing decision definition";
  public static final String SKIP_REASON_MISSING_ROOT_DECISION_INSTANCE = "Missing root decision instance";
  public static final String SKIP_REASON_UNSUPPORTED_SA_TASKS = "C7 standalone user tasks not supported in C8.";
  public static final String SKIP_REASON_UNSUPPORTED_CMMN_VARIABLES = "C7 CMMN variables not supported in C8.";
  public static final String SKIP_REASON_UNSUPPORTED_CMMN_TASKS = "C7 CMMN user tasks not supported in C8.";
  public static final String SKIP_REASON_MISSING_JOB_REFERENCE = "Missing job reference";
  public static final String SKIP_REASON_UNSUPPORTED_JOBS = "Only async-before and async-after jobs are supported for migration.";
  public static final String SKIP_REASON_DELETED_IN_C8 = "Parent %s with C8 key [%s] has been deleted already in C8.";
  public static final String SKIP_REASON_DELETED_IN_C8_ASSOCIATED = "Parent %s with C8 process instance key [%s] and flow node ID [%s] has been deleted already in C8.";

  // HistoryMigrator Messages
  public static final String MIGRATING = "Migrating {}s.";
  public static final String RETRYING = "Retrying {}s.";
  public static final String MIGRATING_DEFINITION = "Migrating {} definition with C7 ID: [{}]";

  public static final String MIGRATING_INSTANCE = "Migrating historic {} instance with C7 ID: [{}]";

  public static final String MIGRATING_INCIDENT = "Migrating historic incident with C7 ID: [{}]";

  public static final String MIGRATING_VARIABLE = "Migrating historic variables with C7 ID: [{}]";

  public static final String MIGRATING_USER_TASK = "Migrating historic user task with C7 ID: [{}]";

  public static final String MIGRATING_FLOW_NODE = "Migrating historic flow nodes with C7 ID: [{}]";

  public static final String MIGRATING_FORM = "Migrating form with C7 ID: [{}]";

  public static final String MIGRATING_DECISION_REQUIREMENT = "Migrating decision requirements with C7 ID: [{}]";

  public static final String MIGRATING_AUDIT_LOGS = "Migrating audit logs with C7 ID: [{}]";

  public static final String MIGRATING_JOB = "Migrating historic job with C7 job ID: [{}]";

  public static final String MIGRATING_EXTERNAL_TASK = "Migrating historic external task with C7 external task ID: [{}]";

  public static final String MIGRATING_CANDIDATES = "Migrating candidate users and groups for user task with C7 ID: [{}]";
  public static final String MIGRATING_CANDIDATE_USERS = "Migrating {} candidate user(s) for user task with C7 ID: [{}]";
  public static final String MIGRATING_CANDIDATE_GROUPS = "Migrating {} candidate group(s) for user task with C7 ID: [{}]";

  public static final String SKIPPING = "Migration of {} with C7 ID [{}] skipped. {}";

  public static final String MIGRATION_COMPLETED = "Migration of {} with C7 ID [{}] completed.";
  public static final String UNSUPPORTED_AUDIT_LOG_ENTITY_TYPE = "Unsupported audit log entity type: ";
  public static final String UNSUPPORTED_AUDIT_LOG_OPERATION_TYPE = "Unsupported audit log operation type: ";
  public static final String INSERT_VARIABLE_WITH_LEGACY_C7_ID = "Inserted variable [{}] to "
      + "migrated process instance with legacy C7 ID [{}].";
  public static final String COULD_NOT_BUILD_DECISION_RULE_INDEX = "Could not build ruleIndex map for decision "
    + "definition [{}]; rule indices will fallback to 1.";

  public static void logMigrating(IdKeyMapper.TYPE type) {
    LOGGER.info(MIGRATING, type.getDisplayName());
  }

  public static void logRetrying(IdKeyMapper.TYPE type) {
    LOGGER.info(RETRYING, type.getDisplayName());
  }

  public static void migratingDecisionDefinition(String c7DecisionDefinitionId) {
    LOGGER.debug(MIGRATING_DEFINITION, "decision", c7DecisionDefinitionId);
  }

  public static void logMigrationCompleted(C7Entity<?> entity) {
    LOGGER.debug(MIGRATION_COMPLETED, entity.getType().getDisplayName(), entity.getId());
  }

  public static void logMigratingProcessDefinition(String c7ProcessDefinitionId) {
    LOGGER.debug(MIGRATING_DEFINITION, "process", c7ProcessDefinitionId);
  }

  public static void migratingProcessInstance(String c7ProcessInstanceId) {
    LOGGER.debug(MIGRATING_INSTANCE, "process", c7ProcessInstanceId);
  }

  public static void migratingDecisionInstance(String c7DecisionInstanceId) {
    LOGGER.debug(MIGRATING_INSTANCE, "decision", c7DecisionInstanceId);
  }

  public static void migratingHistoricIncident(String c7IncidentId) {
    LOGGER.debug(MIGRATING_INCIDENT, c7IncidentId);
  }

  public static void migratingHistoricVariable(String c7VariableId) {
    LOGGER.debug(MIGRATING_VARIABLE, c7VariableId);
  }

  public static void logMigratingHistoricUserTask(String c7UserTaskId) {
    LOGGER.debug(MIGRATING_USER_TASK, c7UserTaskId);
  }

  public static void logMigratingAuditLogs(String c7AuditLogId) {
    LOGGER.debug(MIGRATING_AUDIT_LOGS, c7AuditLogId);
  }

  public static void logMigratingCandidates(String c7UserTaskId) {
    LOGGER.debug(MIGRATING_CANDIDATES, c7UserTaskId);
  }

  public static void logMigratingCandidateUsers(int count, String c7UserTaskId) {
    LOGGER.debug(MIGRATING_CANDIDATE_USERS, count, c7UserTaskId);
  }

  public static void logMigratingCandidateGroups(int count, String c7UserTaskId) {
    LOGGER.debug(MIGRATING_CANDIDATE_GROUPS, count, c7UserTaskId);
  }

  public static void logMigratingJob(String c7JobId) {
    LOGGER.debug(MIGRATING_JOB, c7JobId);
  }

  public static void logMigratingExternalTask(String c7ExternalTaskId) {
    LOGGER.debug(MIGRATING_EXTERNAL_TASK, c7ExternalTaskId);
  }

  public static void migratingHistoricFlowNode(String c7FlowNodeId) {
    LOGGER.debug(MIGRATING_FLOW_NODE, c7FlowNodeId);
  }

  public static void migratingDecisionRequirements(String c7DecisionRequirementsId) {
    LOGGER.debug(MIGRATING_DECISION_REQUIREMENT, c7DecisionRequirementsId);
  }

  public static void logSkippingWarn(EntitySkippedException e) {
    C7Entity<?> c7Entity = e.getC7Entity();
    LOGGER.warn(SKIPPING, c7Entity.getType().getDisplayName(), c7Entity.getId(), e.getMessage());
  }

  public static void logSkippingDebug(EntitySkippedException e) {
    C7Entity<?> c7Entity = e.getC7Entity();
    LOGGER.debug(SKIPPING, c7Entity.getType().getDisplayName(), c7Entity.getId(), e.getMessage());
  }

  public static void logMigratingForm(String c7Id) {
    LOGGER.debug(MIGRATING_FORM, c7Id);
  }

  public static void logInsertLegacyIdAsVariable(String c7Id) {
    LOGGER.debug(INSERT_VARIABLE_WITH_LEGACY_C7_ID, LEGACY_ID_VAR_NAME, c7Id);
  }

  public static void logCouldNotBuildDecisionRuleIndex(String c7Id) {
    LOGGER.warn(COULD_NOT_BUILD_DECISION_RULE_INDEX, c7Id);
  }

  // PartitionSupplier logging methods
  public static void logUsingConfiguredPartitionCount(int partitionCount, java.util.List<Integer> partitionIds) {
    LOGGER.info(USING_CONFIGURED_PARTITION_COUNT, partitionCount, partitionIds);
  }

  public static void logFetchedPartitionsFromTopology(int count, java.util.List<Integer> partitionIds) {
    LOGGER.info(FETCHED_PARTITIONS_FROM_TOPOLOGY, count, partitionIds);
  }
}
