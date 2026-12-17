/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl.history.migrator;

import static io.camunda.migration.data.constants.MigratorConstants.C7_HISTORY_PARTITION_ID;
import static io.camunda.migration.data.constants.MigratorConstants.C7_NULL_PLACEHOLDER;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_BELONGS_TO_SKIPPED_TASK;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_JOB_REFERENCE;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_PROCESS_DEFINITION;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_PROCESS_INSTANCE;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_ROOT_PROCESS_INSTANCE;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.logMigratingAuditLogs;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.HISTORY_AUDIT_LOG;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.HISTORY_EXTERNAL_TASK;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.HISTORY_JOB;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.HISTORY_PROCESS_DEFINITION;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.HISTORY_PROCESS_INSTANCE;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.HISTORY_USER_TASK;
import static io.camunda.migration.data.impl.util.ConverterUtil.getNextKey;

import io.camunda.db.rdbms.write.domain.AuditLogDbModel;
import io.camunda.db.rdbms.write.domain.AuditLogDbModel.Builder;
import io.camunda.db.rdbms.write.domain.UserTaskDbModel;
import io.camunda.migration.data.exception.EntityInterceptorException;
import io.camunda.migration.data.impl.history.C7Entity;
import io.camunda.migration.data.impl.util.SkipReasons;
import io.camunda.migration.data.impl.persistence.IdKeyMapper;
import java.util.Date;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import org.camunda.bpm.engine.EntityTypes;
import org.camunda.bpm.engine.history.UserOperationLogEntry;
import org.springframework.stereotype.Service;

/**
 * Service class responsible for migrating audit log entries from Camunda 7 to Camunda 8.
 * <p>
 * Audit logs in Camunda 7 (UserOperationLogEntry) track user operations and changes made to
 * process instances, tasks, and other entities. This migrator converts these entries to the
 * Camunda 8 audit log format.
 * </p>
 */
@Service
public class AuditLogMigrator extends HistoryEntityMigrator<UserOperationLogEntry, AuditLogDbModel> {

  @Override
  public BiConsumer<Consumer<UserOperationLogEntry>, Date> fetchForMigrateHandler() {
    return c7Client::fetchAndHandleUserOperationLogEntries;
  }

  @Override
  public Function<String, UserOperationLogEntry> fetchForRetryHandler() {
    return c7Client::getUserOperationLogEntry;
  }

  @Override
  public IdKeyMapper.TYPE getType() {
    return HISTORY_AUDIT_LOG;
  }

  /**
   * Migrates a single audit log entry from Camunda 7 to Camunda 8.
   * <p>
   * Audit log entries track user operations such as creating, updating, or deleting
   * process instances, tasks, variables, and other entities. The migration preserves
   * the operation details, timestamps, and user information.
   * </p>
   *
   * @param c7AuditLog the user operation log entry from Camunda 7 to be migrated
   * @throws EntityInterceptorException if an error occurs during entity conversion
   */
  @Override
  public MigrationResult migrateTransactionally(UserOperationLogEntry c7AuditLog) {
    String c7AuditLogId = c7AuditLog.getOperationId();
    if (shouldMigrate(c7AuditLogId, HISTORY_AUDIT_LOG)) {
      logMigratingAuditLogs(c7AuditLogId);

      var auditLogDbModelBuilder = new Builder();

      String key = String.format("%s-%s", C7_HISTORY_PARTITION_ID, getNextKey());
      auditLogDbModelBuilder.auditLogKey(key);

      var skipReasons = new SkipReasons();
      resolveProcessInstanceKeys(auditLogDbModelBuilder, c7AuditLog, skipReasons);
      resolveProcessDefinitionKey(auditLogDbModelBuilder, c7AuditLog, skipReasons);
      resolveUserTaskKey(auditLogDbModelBuilder, c7AuditLog, skipReasons);
      resolveJobKey(auditLogDbModelBuilder, c7AuditLog);

      // Assign partition: inherit from root process instance, or use random if none
      Integer partitionId = partitionSupplier.getPartitionIdByRootProcessInstance(c7AuditLog.getRootProcessInstanceId());
      if (partitionId != null) {
        auditLogDbModelBuilder.partitionId(partitionId);
      } // else: only null when anyway skipped later

      setHistoryCleanupDate(c7AuditLog, auditLogDbModelBuilder);
      var c7Entity = C7Entity.of(c7AuditLog);
      AuditLogDbModel dbModel = convert(c7Entity, auditLogDbModelBuilder, skipReasons);

      // Ensure entityKey is never null: C8's AuditLogEntity contract requires a non-null entityKey.
      if (dbModel.entityKey() == null) {
        dbModel = dbModel.copy(b ->
            ((Builder) b).entityKey(C7_NULL_PLACEHOLDER));
      }

      skipReasons.addIf(c7AuditLog.getProcessDefinitionKey() != null && dbModel.processDefinitionKey() == null,
          SKIP_REASON_MISSING_PROCESS_DEFINITION);

      String c7ProcessInstanceId = c7AuditLog.getProcessInstanceId();
      boolean processInstanceMissing = c7ProcessInstanceId != null && dbModel.processInstanceKey() == null;
      skipReasons.addIf(processInstanceMissing, SKIP_REASON_MISSING_PROCESS_INSTANCE);

      String c7RootProcessInstanceId = c7AuditLog.getRootProcessInstanceId();
      skipReasons.addIf(c7RootProcessInstanceId != null && isMissingRootProcessInstance(dbModel.rootProcessInstanceKey(),
          c7RootProcessInstanceId, c7ProcessInstanceId, processInstanceMissing), SKIP_REASON_MISSING_ROOT_PROCESS_INSTANCE);

      // tasks and jobs of a process instance are only migrated together with their process instance
      if (!processInstanceMissing) {
        skipReasons.addIf(c7AuditLog.getTaskId() != null && dbModel.userTaskKey() == null,
            SKIP_REASON_BELONGS_TO_SKIPPED_TASK);
        skipReasons.addIf(c7AuditLog.getJobId() != null && dbModel.jobKey() == null, SKIP_REASON_MISSING_JOB_REFERENCE);
      }

      throwIfSkipped(c7Entity, skipReasons);

      c8Client.insertAuditLog(dbModel);

      return MigrationResult.of(dbModel.auditLogKey());
    }

    return null;
  }

  /**
   * Resolves and sets process instance keys on the builder.
   * <p>
   * This method looks up the Camunda 8 keys for process instances based on the
   * Camunda 7 IDs from the audit log entry:
   * <ul>
   *   <li>processInstanceKey - from C7 process instance ID</li>
   *   <li>rootProcessInstanceKey - from C7 root process instance ID</li>
   * </ul>
   * Keys are only set if the corresponding entity has already been migrated.
   * If the entity type is PROCESS_INSTANCE, also sets the entityKey.
   * </p>
   *
   * @param builder the audit log builder
   * @param c7AuditLog the user operation log entry from Camunda 7
   * @param skipReasons the collector for missing C8 entities
   */
  protected void resolveProcessInstanceKeys(Builder builder, UserOperationLogEntry c7AuditLog, SkipReasons skipReasons) {
    String c7ProcessInstanceId = c7AuditLog.getProcessInstanceId();
    String c7RootProcessInstanceId = c7AuditLog.getRootProcessInstanceId();
    if (c7ProcessInstanceId != null && isMigrated(c7ProcessInstanceId, HISTORY_PROCESS_INSTANCE)) {
      var processInstance = findProcessInstanceByC7Id(c7ProcessInstanceId, skipReasons);
      if (processInstance != null) {
        var processInstanceKey = processInstance.processInstanceKey();
        builder.processInstanceKey(processInstanceKey);
        if (EntityTypes.PROCESS_INSTANCE.equals(c7AuditLog.getEntityType())) {
          builder.entityKey(String.valueOf(processInstanceKey));
        }
      }
    }

    Long rootProcessInstanceKey = findRootProcessInstanceKey(c7RootProcessInstanceId, skipReasons);
    if (rootProcessInstanceKey != null) {
      builder.rootProcessInstanceKey(rootProcessInstanceKey);
    }
  }

  /**
   * Resolves and sets process definition key on the builder.
   * <p>
   * This method looks up the Camunda 8 key for the process definition based on the
   * Camunda 7 process definition ID from the audit log entry.
   * The key is only set if the process definition has already been migrated.
   * If the entity type is PROCESS_DEFINITION, also sets the entityKey.
   * </p>
   *
   * @param builder the audit log builder
   * @param c7AuditLog the user operation log entry from Camunda 7
   * @param skipReasons the collector for missing C8 entities
   */
  protected void resolveProcessDefinitionKey(Builder builder, UserOperationLogEntry c7AuditLog, SkipReasons skipReasons) {
    String c7ProcessDefinitionId = c7AuditLog.getProcessDefinitionId();
    if (c7ProcessDefinitionId != null && isMigrated(c7ProcessDefinitionId, HISTORY_PROCESS_DEFINITION)) {
      Long processDefinitionKey = findProcessDefinitionKey(c7ProcessDefinitionId, skipReasons);
      builder.processDefinitionKey(processDefinitionKey);
      if (EntityTypes.PROCESS_DEFINITION.equals(c7AuditLog.getEntityType())){
        builder.entityKey(String.valueOf(processDefinitionKey));
      }
    }
  }

  /**
   * Resolves and sets user task key on the builder.
   * <p>
   * This method looks up the Camunda 8 key for the user task based on the
   * Camunda 7 task ID from the audit log entry.
   * The key is only set if the user task has already been migrated.
   * Also retrieves the element instance key from the user task and sets it on the builder.
   * If the entity type is TASK, also sets the entityKey.
   * </p>
   *
   * @param builder the audit log builder
   * @param c7AuditLog the user operation log entry from Camunda 7
   * @param skipReasons the collector for missing C8 entities
   */
  protected void resolveUserTaskKey(Builder builder, UserOperationLogEntry c7AuditLog, SkipReasons skipReasons) {
    String c7TaskId = c7AuditLog.getTaskId();
    if (c7TaskId != null && isMigrated(c7TaskId, HISTORY_USER_TASK)) {
      Long taskKey = dbClient.findC8KeyByC7IdAndType(c7TaskId, HISTORY_USER_TASK);
      if (EntityTypes.TASK.equals(c7AuditLog.getEntityType())){
        builder.entityKey(String.valueOf(taskKey));
      }
      builder.userTaskKey(taskKey);
      UserTaskDbModel userTaskDbModel =
          findC8EntityOrAddSkipReason(() -> c8Client.findUserTaskOrThrow(taskKey), skipReasons);
      if (userTaskDbModel != null) {
        builder.elementInstanceKey(userTaskDbModel.elementInstanceKey());
      }
    }
  }

  /**
   * Resolves and sets the job key on the builder.
   * <p>
   * This method looks up the Camunda 8 key for the job based on the
   * Camunda 7 job ID from the audit log entry.
   * The key is only set if the job has already been migrated.
   * </p>
   *
   * @param builder the audit log builder
   * @param c7AuditLog the user operation log entry from Camunda 7
   */
  protected void resolveJobKey(Builder builder, UserOperationLogEntry c7AuditLog) {
    String c7JobId = c7AuditLog.getJobId();
    if (c7JobId != null && EntityTypes.JOB.equals(c7AuditLog.getEntityType())) {
      if (isMigrated(c7JobId, HISTORY_JOB)) {
        Long jobKey = dbClient.findC8KeyByC7IdAndType(c7JobId, HISTORY_JOB);
        builder.jobKey(jobKey);
      } else if (isMigrated(c7JobId, HISTORY_EXTERNAL_TASK)) {
        Long jobKey = dbClient.findC8KeyByC7IdAndType(c7JobId, HISTORY_EXTERNAL_TASK);
        builder.jobKey(jobKey);
      }
    }
  }

  /**
   * Sets the history cleanup date and timestamp on the audit log builder.
   * <p>
   * This method:
   * <ul>
   *   <li>Converts the C7 timestamp to C8 format (OffsetDateTime)</li>
   *   <li>Calculates the history cleanup date based on the configured TTL</li>
   *   <li>Sets both timestamp and historyCleanupDate on the builder</li>
   * </ul>
   * The historyCleanupDate determines when the audit log entry will be eligible
   * for cleanup/deletion in Camunda 8.
   * </p>
   *
   * @param c7AuditLog the user operation log entry from Camunda 7
   * @param auditLogDbModelBuilder the audit log builder to configure
   */
  protected void setHistoryCleanupDate(UserOperationLogEntry c7AuditLog,
                                       Builder auditLogDbModelBuilder) {
    Date c7EndTime = c7AuditLog.getTimestamp();
    var c8EndTime = calculateEndDate(c7EndTime);
    var c8HistoryCleanupDate = calculateHistoryCleanupDate(c8EndTime, c7AuditLog.getRemovalTime());

    auditLogDbModelBuilder
        .historyCleanupDate(c8HistoryCleanupDate)
        .timestamp(c8EndTime);
  }
}
