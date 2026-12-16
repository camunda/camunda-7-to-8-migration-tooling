/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.qa.history;

import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.HISTORY_PROCESS_DEFINITION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;

import io.camunda.migration.data.impl.clients.DbClient;
import io.camunda.migration.data.impl.persistence.IdKeyMapper;
import io.camunda.migration.data.qa.util.WhiteBox;
import java.util.Date;
import java.util.concurrent.atomic.AtomicInteger;
import org.camunda.bpm.engine.impl.util.ClockUtil;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

@WhiteBox
@TestPropertySource(properties = { "camunda.migrator.batch-size=2" })
public class HistoryBatchTransactionTest extends HistoryMigrationAbstractTest {

  protected static final DataAccessException SIMULATED_MAPPING_FAILURE =
      new DataAccessException("Simulated mapping insert failure") {};

  @MockitoSpyBean
  protected DbClient dbClient;

  @Test
  public void shouldRollbackOnlyTheFailingBatch() {
    // given
    for (int i = 0; i < 4; i++) {
      ClockUtil.offset(1_000L * i);
      deployer.deployCamunda7Process("simpleProcess.bpmn");
    }
    // the third definition is migrated successfully but rolled back together with the failing fourth one
    failOnInsertNumber(4);

    // when
    assertThatThrownBy(() -> historyMigrator.migrateByType(HISTORY_PROCESS_DEFINITION))
        .isSameAs(SIMULATED_MAPPING_FAILURE);

    // then
    assertThat(dbClient.countMigratedByType(HISTORY_PROCESS_DEFINITION)).isEqualTo(2L);
    assertThat(searchHistoricProcessDefinitions("simpleProcess")).hasSize(2);

    // when
    historyMigrator.migrateByType(HISTORY_PROCESS_DEFINITION);

    // then
    assertThat(dbClient.countMigratedByType(HISTORY_PROCESS_DEFINITION)).isEqualTo(4L);
    assertThat(searchHistoricProcessDefinitions("simpleProcess")).hasSize(4);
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
}
