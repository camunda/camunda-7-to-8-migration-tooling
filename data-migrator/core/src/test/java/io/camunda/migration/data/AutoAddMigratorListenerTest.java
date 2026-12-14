/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.camunda.migration.data.config.property.MigratorProperties;
import io.camunda.migration.data.impl.AutoDeployer;
import io.camunda.zeebe.model.bpmn.Bpmn;
import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import io.camunda.zeebe.model.bpmn.instance.StartEvent;
import io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeExecutionListener;
import io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeExecutionListenerEventType;
import io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeExecutionListeners;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class AutoAddMigratorListenerTest {

  protected AutoDeployer autoDeployer;
  protected MigratorProperties migratorProperties;

  @TempDir
  protected Path tempDir;

  @BeforeEach
  public void setUp() throws Exception {
    autoDeployer = new AutoDeployer();
    migratorProperties = new MigratorProperties();

    Field field = AutoDeployer.class.getDeclaredField("migratorProperties");
    field.setAccessible(true);
    field.set(autoDeployer, migratorProperties);
  }

  @Test
  public void shouldAddListenerToProcessStartEvents() throws IOException {
    // given
    BpmnModelInstance model = Bpmn.createExecutableProcess("process")
        .startEvent("noneStart").endEvent()
        .moveToProcess("process")
        .startEvent("messageStart").message("msg").endEvent()
        .moveToProcess("process")
        .eventSubProcess("eventSubProcess", sub -> sub.startEvent("subStart").timerWithDuration("PT1H").endEvent())
        .done();
    Path file = writeModel("process.bpmn", model);

    // when
    BpmnModelInstance result = readModel(deployedContent(file));

    // then
    assertThat(listenerTypes(result, "noneStart")).containsExactly("migrator");
    assertThat(listenerTypes(result, "messageStart")).containsExactly("migrator");
    assertThat(listenerTypes(result, "subStart")).isEmpty();
    ZeebeExecutionListener listener = listeners(result, "noneStart").getFirst();
    assertThat(listener.getEventType()).isEqualTo(ZeebeExecutionListenerEventType.end);
  }

  @Test
  public void shouldKeepContentWhenListenerAlreadyExists() throws IOException {
    // given
    BpmnModelInstance model = Bpmn.createExecutableProcess("process")
        .startEvent("start").zeebeEndExecutionListener("migrator").endEvent()
        .done();
    Path file = writeModel("process.bpmn", model);

    // when
    byte[] content = deployedContent(file);

    // then
    assertThat(content).isEqualTo(Files.readAllBytes(file));
  }

  @Test
  public void shouldAppendListenerWhenOnlyOtherListenerExists() throws IOException {
    // given
    BpmnModelInstance model = Bpmn.createExecutableProcess("process")
        .startEvent("start").zeebeStartExecutionListener("other").endEvent()
        .done();
    Path file = writeModel("process.bpmn", model);

    // when
    BpmnModelInstance result = readModel(deployedContent(file));

    // then
    assertThat(listenerTypes(result, "start")).containsExactly("other", "migrator");
  }

  @Test
  public void shouldUseValidationJobType() throws IOException {
    // given
    migratorProperties.setJobType("activation");
    migratorProperties.setValidationJobType("=if legacyId != null then \"activation\" else \"noop\"");
    Path file = writeModel("process.bpmn", Bpmn.createExecutableProcess("process").startEvent("start").endEvent().done());

    // when
    BpmnModelInstance result = readModel(deployedContent(file));

    // then
    assertThat(listenerTypes(result, "start")).containsExactly("=if legacyId != null then \"activation\" else \"noop\"");
  }

  @Test
  public void shouldUseJobTypeWhenValidationIsDisabled() throws IOException {
    // given
    migratorProperties.setJobType("activation");
    migratorProperties.setValidationJobType("DISABLED");
    Path file = writeModel("process.bpmn", Bpmn.createExecutableProcess("process").startEvent("start").endEvent().done());

    // when
    BpmnModelInstance result = readModel(deployedContent(file));

    // then
    assertThat(listenerTypes(result, "start")).containsExactly("activation");
  }

  @Test
  public void shouldKeepNonBpmnFilesUnchanged() throws IOException {
    // given
    Path dmnFile = tempDir.resolve("decision.dmn");
    Files.writeString(dmnFile, "<dmn></dmn>");
    Path formFile = tempDir.resolve("form.form");
    Files.writeString(formFile, "{}");

    // when
    Map<String, byte[]> contents = autoDeployer.readResourcesWithMigratorListener(Set.of(dmnFile, formFile));

    // then
    assertThat(contents).containsOnlyKeys(dmnFile.toString(), formFile.toString());
    assertThat(contents.get(dmnFile.toString())).isEqualTo(Files.readAllBytes(dmnFile));
    assertThat(contents.get(formFile.toString())).isEqualTo(Files.readAllBytes(formFile));
  }

  @Test
  public void shouldFailOnInvalidBpmnFile() throws IOException {
    // given
    Path file = tempDir.resolve("invalid.bpmn");
    Files.writeString(file, "<bpmn></bpmn>");

    // when / then
    assertThatThrownBy(() -> autoDeployer.readResourcesWithMigratorListener(Set.of(file)))
        .hasMessageContaining("Failed to add migrator execution listener to BPMN file: " + file);
  }

  protected Path writeModel(String fileName, BpmnModelInstance model) throws IOException {
    Path file = tempDir.resolve(fileName);
    Files.writeString(file, Bpmn.convertToString(model));
    return file;
  }

  protected byte[] deployedContent(Path file) {
    return autoDeployer.readResourcesWithMigratorListener(Set.of(file)).get(file.toString());
  }

  protected static BpmnModelInstance readModel(byte[] content) {
    return Bpmn.readModelFromStream(new ByteArrayInputStream(content));
  }

  protected static List<ZeebeExecutionListener> listeners(BpmnModelInstance model, String startEventId) {
    StartEvent startEvent = model.getModelElementById(startEventId);
    ZeebeExecutionListeners listeners = startEvent.getSingleExtensionElement(ZeebeExecutionListeners.class);
    return listeners == null ? List.of() : List.copyOf(listeners.getExecutionListeners());
  }

  protected static List<String> listenerTypes(BpmnModelInstance model, String startEventId) {
    return listeners(model, startEventId).stream().map(ZeebeExecutionListener::getType).toList();
  }
}
