/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl.history.migrator;

import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_CANNOT_DETERMINE_FLOW_NODE;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_FLOW_NODE;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_PROCESS_DEFINITION;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_PROCESS_INSTANCE;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_MISSING_ROOT_PROCESS_INSTANCE;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.SKIP_REASON_UNSUPPORTED_JOBS;
import static io.camunda.migration.data.impl.logging.HistoryMigratorLogs.logMigratingJob;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.HISTORY_FLOW_NODE;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.HISTORY_JOB;
import static io.camunda.migration.data.impl.util.ConverterUtil.convertDate;
import static io.camunda.migration.data.impl.util.ConverterUtil.getNextKey;
import static org.camunda.bpm.engine.impl.jobexecutor.MessageJobDeclaration.ASYNC_AFTER;
import static org.camunda.bpm.engine.impl.jobexecutor.MessageJobDeclaration.ASYNC_BEFORE;

import io.camunda.db.rdbms.write.domain.JobDbModel;
import io.camunda.migration.data.impl.history.C7Entity;
import io.camunda.migration.data.impl.history.C8EntityNotFoundException;
import io.camunda.migration.data.impl.history.EntitySkippedException;
import io.camunda.migration.data.impl.util.SkipReasons;
import io.camunda.migration.data.impl.persistence.IdKeyMapper;
import io.camunda.search.entities.ProcessInstanceEntity;
import java.util.Date;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import org.camunda.bpm.engine.history.HistoricJobLog;
import org.springframework.stereotype.Service;

/**
 * Service class responsible for migrating historic job log entries from Camunda 7 to Camunda 8.
 * <p>
 * Job logs in Camunda 7 record lifecycle events (creation, execution, failure, deletion) for each
 * job. This migrator converts C7 job log entries to C8 {@link JobDbModel} records, tracking each
 * C7 job by its job ID so that only one C8 record is created per C7 job.
 * </p>
 * <p>
 * The C8 job key is stored in the migration tracking table keyed by the C7 job ID. This allows
 * the {@link IncidentMigrator} to look up the C8 job key when migrating {@code failedJob}
 * incidents.
 * </p>
 */
@Service
public class JobMigrator extends HistoryEntityMigrator<HistoricJobLog, JobDbModel> {

  @Override
  public BiConsumer<Consumer<HistoricJobLog>, Date> fetchForMigrateHandler() {
    return c7Client::fetchAndHandleHistoricJobLogs;
  }

  @Override
  public Function<String, HistoricJobLog> fetchForRetryHandler() {
    return c7Client::getHistoricJobLog;
  }

  @Override
  public IdKeyMapper.TYPE getType() {
    return HISTORY_JOB;
  }

  /**
   * Migrates a single historic job log entry from Camunda 7 to Camunda 8.
   * <p>
   * Uses the C7 job ID as the tracking key, ensuring that only one C8 job record is created
   * per C7 job across multiple log entries.
   * </p>
   *
   * <p>Skip scenarios:
   * <ul>
   *   <li>Job already tracked in the migration table - silently skipped, returns {@code null}</li>
   *   <li>Unsupported job type (not async-before or async-after) - skipped with
   *       {@code SKIP_REASON_UNSUPPORTED_JOBS}</li>
   *   <li>Process definition not yet migrated - skipped with
   *       {@code SKIP_REASON_MISSING_PROCESS_DEFINITION}</li>
   *   <li>Process instance not yet migrated - skipped with
   *       {@code SKIP_REASON_MISSING_PROCESS_INSTANCE}</li>
   *   <li>Root process instance not yet migrated (when part of a process hierarchy) - skipped with
   *       {@code SKIP_REASON_MISSING_ROOT_PROCESS_INSTANCE}</li>
   * </ul>
   *
   * @param c7JobLog the Camunda 7 historic job log entry to migrate
   * @return the C8 job key, or {@code null} if already migrated
   */
  @Override
  public MigrationResult migrateTransactionally(HistoricJobLog c7JobLog) {
    String c7JobId = c7JobLog.getJobId();
    if (shouldMigrate(c7JobId, HISTORY_JOB)) {
      AtomicBoolean hasMultipleFlowNodes = new AtomicBoolean(false);
      String jobDefinitionConfiguration = c7JobLog.getJobDefinitionConfiguration();
      logMigratingJob(c7JobId);
      boolean isAsyncBefore = ASYNC_BEFORE.equals(jobDefinitionConfiguration);
      boolean isAsyncAfter = ASYNC_AFTER.equals(jobDefinitionConfiguration);
      if (!isAsyncBefore && !isAsyncAfter) {
        throw new EntitySkippedException(c7JobLog, SKIP_REASON_UNSUPPORTED_JOBS);
      }

      var skipReasons = new SkipReasons();

      var jobKey = getNextKey();
      var builder = new JobDbModel.Builder().jobKey(jobKey);

      var processDefinitionKey = findProcessDefinitionKey(c7JobLog.getProcessDefinitionId(), skipReasons);
      builder.processDefinitionKey(processDefinitionKey);
      String c7ProcessInstanceId = c7JobLog.getProcessInstanceId();
      ProcessInstanceEntity processInstance = findProcessInstanceByC7Id(c7ProcessInstanceId, skipReasons);
      if (processInstance != null) {
        builder.processInstanceKey(processInstance.processInstanceKey());

        Long elementInstanceKey = findFlowNodeInstanceKey(c7JobLog.getActivityId(), c7ProcessInstanceId,
            hasMultipleFlowNodes);
        if (elementInstanceKey != null) {
          builder.elementInstanceKey(elementInstanceKey);
        }
      }

      String c7RootProcessInstanceId = c7JobLog.getRootProcessInstanceId();
      Long rootProcessInstanceKey = findRootProcessInstanceKey(c7RootProcessInstanceId, skipReasons);
      if (rootProcessInstanceKey != null) {
        builder.rootProcessInstanceKey(rootProcessInstanceKey)
            .partitionId(partitionSupplier.getPartitionIdByRootProcessInstance(c7RootProcessInstanceId));
      }

      // A log entry exists for this job — it is what triggered this migration call — so null is not possible here.
      builder.lastUpdateTime(convertDate(c7Client.getHistoricJobLogLatest(c7JobId).getTimestamp()));

      var c7Entity = C7Entity.of(c7JobLog);
      JobDbModel dbModel = convert(c7Entity, builder, skipReasons);

      skipReasons.addIf(dbModel.processDefinitionKey() == null, SKIP_REASON_MISSING_PROCESS_DEFINITION);

      boolean processInstanceMissing = dbModel.processInstanceKey() == null;
      skipReasons.addIf(processInstanceMissing, SKIP_REASON_MISSING_PROCESS_INSTANCE);

      skipReasons.addIf(isMissingRootProcessInstance(dbModel.rootProcessInstanceKey(), c7RootProcessInstanceId,
          c7ProcessInstanceId, processInstanceMissing), SKIP_REASON_MISSING_ROOT_PROCESS_INSTANCE);

      // flow nodes are only migrated together with their process instance
      if (!processInstanceMissing && dbModel.elementInstanceKey() == null) {
        if (hasMultipleFlowNodes.get()) {
          skipReasons.add(SKIP_REASON_CANNOT_DETERMINE_FLOW_NODE);
        } else if (isAsyncAfter) {
          // the activity was entered, so its flow node must have been deleted in C8 in the meantime
          skipReasons.add(new C8EntityNotFoundException(HISTORY_FLOW_NODE, dbModel.processInstanceKey(),
              c7JobLog.getActivityId()).getMessage());
        } else {
          // C7 did not persist a HistoricActivityInstance for this activity
          skipReasons.add(SKIP_REASON_MISSING_FLOW_NODE);
        }
      }

      throwIfSkipped(c7Entity, skipReasons);

      c8Client.insertJob(dbModel);

      return MigrationResult.of(jobKey);
    }

    return null;
  }

}
