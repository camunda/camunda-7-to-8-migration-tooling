/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */

package io.camunda.migration.data.qa.runtime.element;

import static io.camunda.migration.data.impl.logging.RuntimeMigratorLogs.SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.NO_EXECUTION_LISTENER_OF_TYPE_ERROR;
import static io.camunda.migration.data.impl.logging.RuntimeValidatorLogs.NO_NONE_START_EVENT_ERROR;
import static io.camunda.migration.data.impl.util.SkipReasons.DELIMITER;
import static io.camunda.migration.data.qa.util.LogMessageFormatter.formatMessage;
import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.migration.data.RuntimeMigrator;
import io.camunda.migration.data.qa.runtime.RuntimeMigrationAbstractTest;
import io.github.netmikey.logunit.api.LogCapturer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

public class NoneStartEventNotFoundTest extends RuntimeMigrationAbstractTest {

  @RegisterExtension
  protected LogCapturer logs = LogCapturer.create().captureForType(RuntimeMigrator.class);

  @Test
  public void shouldNotSkipOnNoneStartEventPresent() {
    // given
    deployer.deployProcessInC7AndC8("noneStartProcess.bpmn");

    String id = runtimeService.startProcessInstanceByKey("noneStartProcess").getId();

    // assume
    assertThat(runtimeService.createProcessInstanceQuery().processInstanceId(id).singleResult())
        .as("Unexpected process state: process instance should exist")
        .isNotNull();

    // when
    runtimeMigrator.start();

    // then
    assertThatProcessInstanceCountIsEqualTo(1);
  }

  @Test
  public void shouldSkipOnMissingNoneStartEvent() {
    // given
    deployer.deployProcessInC7AndC8("messageStartEventProcess.bpmn");
     runtimeService.correlateMessage("msgRef");

    // when
    runtimeMigrator.start();

    // then
    assertThatProcessInstanceCountIsEqualTo(0);

    var events = logs.getEvents();
    assertThat(events.stream().filter(event -> event.getMessage()
        .matches(".*C8 process definition \\[id: .+, version: .+\\] should have a None Start Event.*")))
        .hasSize(1);
  }

  @Test
  public void shouldNotSkipOnMultipleStartEventsAndNoneStartEventPresent() {
    // given
    deployer.deployProcessInC7AndC8("multipleStartEvent.bpmn");

    String id = runtimeService.startProcessInstanceByKey("multipleStartEvent").getId();

    // assume
    assertThat(runtimeService.createProcessInstanceQuery().processInstanceId(id).singleResult())
        .as("Unexpected process state: process instance should exist")
        .isNotNull();

    // when
    runtimeMigrator.start();

    // then
    assertThatProcessInstanceCountIsEqualTo(1);
  }

  @Test
  public void shouldCollectAllIndependentStartEventValidationErrors() {
    // given
    deployer.deployCamunda7Process("multipleStartEvent.bpmn");
    deployer.deployCamunda8Process("multipleStartEventWithoutNone.bpmn");

    var process = runtimeService.startProcessInstanceByKey("multipleStartEvent");
    int processDefinitionVersion = camundaClient.newProcessDefinitionSearchRequest()
        .filter(filter -> filter.resourceName(
            "io/camunda/migration/data/bpmn/c8/multipleStartEventWithoutNone.bpmn"))
        .sort(sort -> sort.version().desc())
        .send()
        .join()
        .items()
        .getFirst()
        .getVersion();
    String expectedSkipReason = String.join(DELIMITER,
        String.format(NO_NONE_START_EVENT_ERROR, "multipleStartEvent", processDefinitionVersion),
        String.format(NO_EXECUTION_LISTENER_OF_TYPE_ERROR, "migrator", "Event_0sk7eac", "multipleStartEvent",
            processDefinitionVersion, "migrator"),
        String.format(NO_EXECUTION_LISTENER_OF_TYPE_ERROR, "migrator", "StartEvent_1", "multipleStartEvent",
            processDefinitionVersion, "migrator"));

    // when
    runtimeMigrator.start();

    // then
    assertThatProcessInstanceCountIsEqualTo(0);
    logs.assertContains(formatMessage(SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR, process.getId(), expectedSkipReason));
  }

  @Test
  public void shouldSkipOnNoneStartEventOnlyExistInSubprocess() {
    // given
    deployer.deployProcessInC7AndC8("messageStartEventWithSubprocess.bpmn");

    String id = runtimeService.startProcessInstanceByKey("messageStartEventWithSubprocess").getId();

    // assume
    assertThat(runtimeService.createProcessInstanceQuery().processInstanceId(id).singleResult())
        .as("Unexpected process state: process instance should exist")
        .isNotNull();

    // when
    runtimeMigrator.start();

    // then
    assertThatProcessInstanceCountIsEqualTo(0);

    var events = logs.getEvents();
    assertThat(events.stream().filter(event -> event.getMessage()
        .matches(".*C8 process definition \\[id: .+, version: .+\\] should have a None Start Event.*")))
        .hasSize(1);
  }
}
