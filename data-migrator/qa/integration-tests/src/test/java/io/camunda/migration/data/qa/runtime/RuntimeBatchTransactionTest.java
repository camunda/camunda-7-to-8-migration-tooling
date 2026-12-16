/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.qa.runtime;

import static io.camunda.migration.data.impl.logging.RuntimeMigratorLogs.CANCELING_PROCESS_INSTANCE_AFTER_ROLLBACK;
import static io.camunda.migration.data.impl.logging.RuntimeMigratorLogs.UNKNOWN_TRANSACTION_OUTCOME;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.RUNTIME_PROCESS_INSTANCE;
import static io.camunda.migration.data.qa.util.LogMessageFormatter.formatMessage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import io.camunda.client.api.command.ClientException;
import io.camunda.client.api.search.enums.ProcessInstanceState;
import io.camunda.client.api.search.response.ProcessInstance;
import io.camunda.migration.data.RuntimeMigrator;
import io.camunda.migration.data.impl.BatchedTransaction;
import io.camunda.migration.data.impl.DataSourceRegistry;
import io.camunda.migration.data.impl.clients.DbClient;
import io.camunda.migration.data.impl.persistence.IdKeyMapper;
import io.camunda.migration.data.qa.util.WhiteBox;
import io.github.netmikey.logunit.api.LogCapturer;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.camunda.bpm.engine.impl.util.ClockUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.DefaultTransactionStatus;

@WhiteBox
@TestPropertySource(properties = { "camunda.migrator.batch-size=2" })
public class RuntimeBatchTransactionTest extends RuntimeMigrationAbstractTest {

  protected static final DataAccessException SIMULATED_MAPPING_FAILURE =
      new DataAccessException("Simulated mapping insert failure") {};

  @RegisterExtension
  protected final LogCapturer logs = LogCapturer.create().captureForType(RuntimeMigrator.class);

  @MockitoSpyBean
  protected DbClient dbClient;

  @MockitoSpyBean
  protected DataSourceRegistry dataSourceRegistry;

  @Test
  public void shouldCancelC8ProcessInstancesOfRolledBackBatchOnly() {
    // given
    deployer.deployProcessInC7AndC8("simpleProcess.bpmn");
    List<String> c7ProcessInstanceIds = new ArrayList<>();
    for (int i = 0; i < 4; i++) {
      ClockUtil.offset(1_000L * i);
      c7ProcessInstanceIds.add(runtimeService.startProcessInstanceByKey("simpleProcess").getId());
    }
    List<String> rolledBackC7ProcessInstanceIds = c7ProcessInstanceIds.subList(2, 4);
    // the third instance is migrated successfully but rolled back together with the failing fourth one
    failOnInsertNumber(4);

    // when
    assertThatThrownBy(runtimeMigrator::start).isSameAs(SIMULATED_MAPPING_FAILURE);

    // then
    assertThat(dbClient.countMigratedByType(RUNTIME_PROCESS_INSTANCE)).isEqualTo(2L);
    rolledBackC7ProcessInstanceIds.forEach(c7Id ->
        assertThat(dbClient.checkExistsByC7IdAndType(c7Id, RUNTIME_PROCESS_INSTANCE)).isFalse());
    awaitProcessInstanceStates(2, 2);

    List<Long> canceledProcessInstanceKeys = findProcessInstances(ProcessInstanceState.TERMINATED).stream()
        .map(ProcessInstance::getProcessInstanceKey)
        .toList();
    // every rolled back C7 instance is reported with exactly one of the canceled C8 instances
    rolledBackC7ProcessInstanceIds.forEach(c7Id -> assertThat(canceledProcessInstanceKeys)
        .filteredOn(key -> hasLogMessage(formatMessage(CANCELING_PROCESS_INSTANCE_AFTER_ROLLBACK, key, c7Id)))
        .hasSize(1));

    // when
    runtimeMigrator.start();

    // then
    assertThat(dbClient.countMigratedByType(RUNTIME_PROCESS_INSTANCE)).isEqualTo(4L);
    rolledBackC7ProcessInstanceIds.forEach(c7Id ->
        assertThat(dbClient.checkHasC8KeyByC7IdAndType(c7Id, RUNTIME_PROCESS_INSTANCE)).isTrue());
    awaitProcessInstanceStates(4, 2);
  }

  @Test
  public void shouldReportC8ProcessInstanceWhenCommitOutcomeIsUnknown() {
    // given
    deployer.deployProcessInC7AndC8("simpleProcess.bpmn");
    String c7ProcessInstanceId = runtimeService.startProcessInstanceByKey("simpleProcess").getId();
    TransactionSystemException commitFailure = new TransactionSystemException("Simulated commit failure");
    PlatformTransactionManager failingCommitTxManager =
        new DataSourceTransactionManager(dataSourceRegistry.getMigratorDataSource()) {
          @Override
          protected void doCommit(DefaultTransactionStatus status) {
            // the commit fails without persisting the pending mapping
            try {
              DataSourceUtils.getConnection(obtainDataSource()).rollback();
            } catch (SQLException e) {
              throw new IllegalStateException(e);
            }
            throw commitFailure;
          }
        };
    doAnswer(invocation -> new BatchedTransaction(failingCommitTxManager, invocation.<Integer>getArgument(0)))
        .when(dataSourceRegistry).createMigratorBatchedTransaction(anyInt());

    // when
    assertThatThrownBy(runtimeMigrator::start).isSameAs(commitFailure);

    // then
    assertThat(dbClient.checkExistsByC7IdAndType(c7ProcessInstanceId, RUNTIME_PROCESS_INSTANCE)).isFalse();
    awaitProcessInstanceStates(1, 0);
    Long processInstanceKey = findProcessInstances(ProcessInstanceState.ACTIVE).getFirst().getProcessInstanceKey();
    logs.assertContains(formatMessage(UNKNOWN_TRANSACTION_OUTCOME, processInstanceKey, c7ProcessInstanceId));
    logs.assertDoesNotContain(formatMessage(CANCELING_PROCESS_INSTANCE_AFTER_ROLLBACK, processInstanceKey,
        c7ProcessInstanceId));
  }

  protected void failOnInsertNumber(int failingInsert) {
    AtomicInteger callCount = new AtomicInteger(0);
    doAnswer(invocation -> {
      if (callCount.incrementAndGet() == failingInsert) {
        throw SIMULATED_MAPPING_FAILURE;
      }
      return invocation.callRealMethod();
    }).when(dbClient).insert(anyString(), anyString(), any(Date.class), any(IdKeyMapper.TYPE.class), any(), any());
  }

  protected boolean hasLogMessage(String message) {
    return logs.getEvents().stream().anyMatch(event -> event.getMessage().equals(message));
  }

  protected void awaitProcessInstanceStates(int active, int canceled) {
    Awaitility.await().ignoreException(ClientException.class).untilAsserted(() -> {
      assertThat(findProcessInstances(ProcessInstanceState.ACTIVE)).hasSize(active);
      assertThat(findProcessInstances(ProcessInstanceState.TERMINATED)).hasSize(canceled);
    });
  }

  protected List<ProcessInstance> findProcessInstances(ProcessInstanceState state) {
    return camundaClient.newProcessInstanceSearchRequest()
        .filter(filter -> filter.processDefinitionId("simpleProcess").state(state))
        .execute()
        .items();
  }
}
