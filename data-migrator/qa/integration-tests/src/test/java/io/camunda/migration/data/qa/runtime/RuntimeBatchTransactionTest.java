/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.qa.runtime;

import static io.camunda.migration.data.impl.logging.RuntimeMigratorLogs.CANCELING_PROCESS_INSTANCE_AFTER_ROLLBACK;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.RUNTIME_PROCESS_INSTANCE;
import static io.camunda.migration.data.qa.util.LogMessageFormatter.formatMessage;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import io.camunda.client.api.command.ClientException;
import io.camunda.client.api.search.enums.ProcessInstanceState;
import io.camunda.client.api.search.response.ProcessInstance;
import io.camunda.migration.data.RuntimeMigrator;
import io.camunda.migration.data.impl.clients.DbClient;
import io.camunda.migration.data.impl.persistence.IdKeyMapper;
import io.camunda.migration.data.qa.util.WhiteBox;
import io.github.netmikey.logunit.api.LogCapturer;
import java.util.Date;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.camunda.bpm.engine.impl.util.ClockUtil;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@WhiteBox
@TestPropertySource(properties = { "camunda.migrator.batch-size=2" })
public class RuntimeBatchTransactionTest extends RuntimeMigrationAbstractTest {

  protected static final DataAccessException SIMULATED_MAPPING_FAILURE =
      new DataAccessException("Simulated mapping insert failure") {};

  @RegisterExtension
  protected final LogCapturer logs = LogCapturer.create().captureForType(RuntimeMigrator.class);

  @MockitoSpyBean
  protected DbClient dbClient;

  @Test
  public void shouldCancelC8ProcessInstancesOfRolledBackBatchOnly() {
    // given
    deployer.deployProcessInC7AndC8("simpleProcess.bpmn");
    String lastC7ProcessInstanceId = null;
    for (int i = 0; i < 3; i++) {
      ClockUtil.offset(1_000L * i);
      lastC7ProcessInstanceId = runtimeService.startProcessInstanceByKey("simpleProcess").getId();
    }
    failOnInsertNumber(3);

    // when
    assertThatThrownBy(runtimeMigrator::start).isSameAs(SIMULATED_MAPPING_FAILURE);

    // then
    assertThat(dbClient.countMigratedByType(RUNTIME_PROCESS_INSTANCE)).isEqualTo(2L);
    assertThat(dbClient.checkExistsByC7IdAndType(lastC7ProcessInstanceId, RUNTIME_PROCESS_INSTANCE)).isFalse();
    awaitProcessInstanceStates(2, 1);

    Long canceledProcessInstanceKey = findProcessInstances(ProcessInstanceState.CANCELED).getFirst().getProcessInstanceKey();
    logs.assertContains(formatMessage(CANCELING_PROCESS_INSTANCE_AFTER_ROLLBACK, canceledProcessInstanceKey,
        lastC7ProcessInstanceId));

    // when
    runtimeMigrator.start();

    // then
    assertThat(dbClient.countMigratedByType(RUNTIME_PROCESS_INSTANCE)).isEqualTo(3L);
    assertThat(dbClient.checkHasC8KeyByC7IdAndType(lastC7ProcessInstanceId, RUNTIME_PROCESS_INSTANCE)).isTrue();
    awaitProcessInstanceStates(3, 1);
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

  protected void awaitProcessInstanceStates(int active, int canceled) {
    Awaitility.await().ignoreException(ClientException.class).untilAsserted(() -> {
      assertThat(findProcessInstances(ProcessInstanceState.ACTIVE)).hasSize(active);
      assertThat(findProcessInstances(ProcessInstanceState.CANCELED)).hasSize(canceled);
    });
  }

  protected List<ProcessInstance> findProcessInstances(ProcessInstanceState state) {
    return camundaClient.newProcessInstanceSearchRequest()
        .filter(filter -> filter.processDefinitionId("simpleProcess").state(state))
        .execute()
        .items();
  }
}
