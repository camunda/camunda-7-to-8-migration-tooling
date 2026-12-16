/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl.logging;

import io.camunda.migration.data.RuntimeMigrator;
import java.util.Date;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Logs debug messages for RuntimeMigrator operations
 */
public class RuntimeMigratorLogs {

  protected static final Logger LOGGER = LoggerFactory.getLogger(RuntimeMigrator.class);

  // RuntimeMigrator Messages
  public static final String STARTING_NEW_C8_PROCESS_INSTANCE = "Starting new C8 process instance with C7 ID: [{}]";
  public static final String STARTED_C8_PROCESS_INSTANCE = "Started C8 process instance with processInstanceKey: [{}]";
  public static final String STACKTRACE = "Stacktrace:";
  public static final String SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR = "Skipping process instance with C7 ID [{}]: {}";
  public static final String SKIPPING_PROCESS_INSTANCE_VARIABLE_ERROR = SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR + " Enable DEBUG level to print the stacktrace.";
  public static final String FETCHING_PROCESS_INSTANCES = "Fetching process instances to migrate";
  public static final String FETCHING_LATEST_CREATE_TIME = "Fetching latest create time of process instances";
  public static final String LATEST_CREATE_TIME = "Latest create time: {}";
  public static final String PROCESS_INSTANCE_NOT_EXISTS = "Process instance with C7 ID {} doesn't exist anymore. Has it been completed or cancelled in the meantime?";
  public static final String ACTIVATING_MIGRATOR_JOBS = "Activating migrator jobs";
  public static final String MIGRATOR_JOBS_FOUND = "Migrator jobs found: {}";
  public static final String COLLECTING_ACTIVE_DESCENDANT_ACTIVITIES = "Collecting active descendant activity instances for activityId [{}]";
  public static final String FOUND_ACTIVE_ACTIVITIES_TO_ACTIVATE = "Found {} active activity instances to activate";
  public static final String NOT_ACTIVATING_JOINING_PARALLEL_GATEWAY = "Not activating joining parallel gateway [{}] for C8 process instance with key [{}] (C7 ID [{}]). Once all remaining incoming branches have reached the gateway, the process instance waits there and must be resolved manually, e.g., via process instance modification in Operate.";
  public static final String EXTERNALLY_STARTED_PROCESS_INSTANCE = "Process instance with key [{}] was externally started, skipping migrator job activation.";
  public static final String CANCELING_PROCESS_INSTANCE_AFTER_ROLLBACK = "Transaction rolled back: canceling C8 process instance with key [{}] (C7 ID [{}]) to revert its migration.";
  public static final String UNKNOWN_TRANSACTION_OUTCOME = "Outcome of the transaction storing the mapping of C8 process instance with key [{}] (C7 ID [{}]) is unknown. Before retrying the migration, check whether the mapping exists; if it does not, cancel the C8 process instance manually to avoid a duplicate.";
  public static final String FAILED_TO_CANCEL_PROCESS_INSTANCE_AFTER_ROLLBACK = "Failed to cancel C8 process instance with key [{}] (C7 ID [{}]) after transaction rollback. Cancel it manually before retrying the migration of this process instance.";

  public static void startingNewC8ProcessInstance(String c7ProcessInstanceId) {
    LOGGER.debug(STARTING_NEW_C8_PROCESS_INSTANCE, c7ProcessInstanceId);
  }

  public static void startedC8ProcessInstance(Long processInstanceKey) {
    LOGGER.debug(STARTED_C8_PROCESS_INSTANCE, processInstanceKey);
  }

  public static void skippingProcessInstanceVariableError(String c7ProcessInstanceId, String message) {
    LOGGER.info(SKIPPING_PROCESS_INSTANCE_VARIABLE_ERROR, c7ProcessInstanceId, message);
  }

  public static void stacktrace(Exception e) {
    LOGGER.debug(STACKTRACE, e);
  }

  public static void skippingProcessInstanceValidationError(String c7ProcessInstanceId, String message) {
    LOGGER.warn(SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR, c7ProcessInstanceId, message);
  }

  public static void fetchingProcessInstances() {
    LOGGER.info(FETCHING_PROCESS_INSTANCES);
  }

  public static void fetchingLatestCreateTime() {
    LOGGER.debug(FETCHING_LATEST_CREATE_TIME);
  }

  public static void latestCreateTime(Date createTime) {
    LOGGER.debug(LATEST_CREATE_TIME, createTime);
  }

  public static void processInstanceNotExists(String c7ProcessInstanceId) {
    LOGGER.warn(PROCESS_INSTANCE_NOT_EXISTS, c7ProcessInstanceId);
  }

  public static void activatingMigratorJobs() {
    LOGGER.info(ACTIVATING_MIGRATOR_JOBS);
  }

  public static void migratorJobsFound(int size) {
    LOGGER.debug(MIGRATOR_JOBS_FOUND, size);
  }

  public static void collectingActiveDescendantActivities(String activityId) {
    LOGGER.debug(COLLECTING_ACTIVE_DESCENDANT_ACTIVITIES, activityId);
  }

  public static void foundActiveActivitiesToActivate(int size) {
    LOGGER.debug(FOUND_ACTIVE_ACTIVITIES_TO_ACTIVATE, size);
  }

  public static void externallyStartedProcessInstance(long processInstanceKey) {
    LOGGER.info(EXTERNALLY_STARTED_PROCESS_INSTANCE, processInstanceKey);
  }

  public static void notActivatingJoiningParallelGateway(String activityId, long processInstanceKey, String c7ProcessInstanceId) {
    LOGGER.warn(NOT_ACTIVATING_JOINING_PARALLEL_GATEWAY, activityId, processInstanceKey, c7ProcessInstanceId);
  }

  public static void cancelingProcessInstanceAfterRollback(Long processInstanceKey, String c7ProcessInstanceId) {
    LOGGER.warn(CANCELING_PROCESS_INSTANCE_AFTER_ROLLBACK, processInstanceKey, c7ProcessInstanceId);
  }

  public static void failedToCancelProcessInstanceAfterRollback(Long processInstanceKey, String c7ProcessInstanceId, Exception e) {
    LOGGER.error(FAILED_TO_CANCEL_PROCESS_INSTANCE_AFTER_ROLLBACK, processInstanceKey, c7ProcessInstanceId, e);
  }

  public static void unknownTransactionOutcome(Long processInstanceKey, String c7ProcessInstanceId) {
    LOGGER.error(UNKNOWN_TRANSACTION_OUTCOME, processInstanceKey, c7ProcessInstanceId);
  }
}
