/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.qa.runtime;

import static io.camunda.migration.data.MigratorMode.RETRY_SKIPPED;
import static io.camunda.migration.data.impl.logging.RuntimeMigratorLogs.SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.NO_C8_DEPLOYMENT_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.NO_EXECUTION_LISTENER_OF_TYPE_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.NO_NONE_START_EVENT_ERROR;
import static io.camunda.migration.data.impl.logging.VariableServiceLogs.BYTE_ARRAY_UNSUPPORTED_ERROR;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE.RUNTIME_PROCESS_INSTANCE;
import static io.camunda.migration.data.qa.util.LogMessageFormatter.formatMessage;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.migration.data.RuntimeMigrator;
import io.camunda.migration.data.config.property.MigratorProperties;
import io.camunda.migration.data.impl.persistence.IdKeyMapper;
import io.camunda.migration.data.qa.util.WhiteBox;
import io.github.netmikey.logunit.api.LogCapturer;
import java.util.HashMap;
import java.util.Map;
import org.camunda.bpm.engine.runtime.ProcessInstance;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;

@WhiteBox
public class SkipReasonUpdateOnRetryTest extends RuntimeMigrationAbstractTest {

  @RegisterExtension
  protected final LogCapturer logs = LogCapturer.create().captureForType(RuntimeMigrator.class);

  @Autowired
  protected MigratorProperties migratorProperties;

  @Autowired
  protected IdKeyMapper idKeyMapper;

  @AfterEach
  void cleanUp() {
    migratorProperties.setSaveSkipReason(false);
  }

  @Test
  public void shouldUpdateSkipReasonWhenFailingActivateJob() {
    // given
    migratorProperties.setSaveSkipReason(true);
    deployer.deployProcessInC7AndC8("noMigratorListener.bpmn");
    Map<String, Object> variables = new HashMap<>();
    variables.put("unsupportedVar", "hello".getBytes());
    var process = runtimeService.startProcessInstanceByKey("noMigratorListener", variables);

    // when
    runtimeMigrator.start();

    // then
    String originalSkipReason = String.format(NO_EXECUTION_LISTENER_OF_TYPE_ERROR, "migrator", "Event_1px2j50", "noMigratorListener", 1, "migrator");
    verifySkippedViaLogs(process, originalSkipReason);
    verifyPersistedSkipReason(process.getId(), originalSkipReason);

    // given
    deployer.deployCamunda8Process("addedMigratorListenerProcess.bpmn");

    // when
    runtimeMigrator.setMode(RETRY_SKIPPED);
    runtimeMigrator.start();

    // then
    verifySkippedViaLogs(process, BYTE_ARRAY_UNSUPPORTED_ERROR);
    verifyPersistedSkipReason(process.getId(), BYTE_ARRAY_UNSUPPORTED_ERROR);
  }

  @Test
  public void shouldUpdateSkipReasonWhenFailingBPMNValidation() {
    // given
    migratorProperties.setSaveSkipReason(true);
    deployer.deployCamunda7Process("messageStartEventProcess.bpmn");
    var process = runtimeService.startProcessInstanceByKey("MessageStartEventProcessId");

    // when
    runtimeMigrator.start();

    // then
    String expectedSkipReason = String.format(NO_C8_DEPLOYMENT_ERROR, "MessageStartEventProcessId", process.getId());
    verifySkippedViaLogs(process, expectedSkipReason);
    verifyPersistedSkipReason(process.getId(), expectedSkipReason);

    // given
    deployer.deployCamunda8Process("messageStartEventProcess.bpmn");

    // when
    runtimeMigrator.setMode(RETRY_SKIPPED);
    runtimeMigrator.start();

    // then
    String updatedSkipReason = String.format(NO_NONE_START_EVENT_ERROR, "MessageStartEventProcessId", 1);
    verifySkippedViaLogs(process, updatedSkipReason);
    verifyPersistedSkipReason(process.getId(), updatedSkipReason);
  }

  @Test
  public void shouldNotSaveSkipReasonDuringRetry() {
    // given
    migratorProperties.setSaveSkipReason(false);
    deployer.deployCamunda7Process("messageStartEventProcess.bpmn");
    var process = runtimeService.startProcessInstanceByKey("MessageStartEventProcessId");

    // when
    runtimeMigrator.start();

    // then
    assertThatProcessInstanceCountIsEqualTo(0);
    verifySkippedViaLogs(process, String.format(NO_C8_DEPLOYMENT_ERROR, "MessageStartEventProcessId", process.getId()));

    // given
    deployer.deployCamunda8Process("messageStartEventProcess.bpmn");

    // when
    runtimeMigrator.setMode(RETRY_SKIPPED);
    runtimeMigrator.start();

    // then
    verifySkippedViaLogs(process, String.format(NO_C8_DEPLOYMENT_ERROR, "MessageStartEventProcessId", process.getId()));
    verifyPersistedSkipReason(process.getId(), null);
  }

  protected void verifyPersistedSkipReason(String c7Id, String expectedSkipReason) {
    var savedInstance = idKeyMapper.findSkippedByTypeWithOffset(RUNTIME_PROCESS_INSTANCE, 0, 100).stream()
        .filter(instance -> instance.getC7Id().equals(c7Id))
        .findFirst()
        .orElseThrow();
    assertThat(savedInstance.getSkipReason()).isEqualTo(expectedSkipReason);
  }

  protected void verifySkippedViaLogs(ProcessInstance process, String expectedSkipReason) {
    assertThatProcessInstanceCountIsEqualTo(0);

    // Verify skip occurred via logs using constant from RuntimeMigratorLogs
    logs.assertContains(formatMessage(SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR, process.getId(), expectedSkipReason));
  }
}
