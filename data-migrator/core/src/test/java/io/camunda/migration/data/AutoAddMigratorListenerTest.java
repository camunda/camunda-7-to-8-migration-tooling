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

import io.camunda.migration.data.config.property.C8Properties;
import io.camunda.migration.data.config.property.MigratorProperties;
import io.camunda.migration.data.impl.AutoDeployer;
import io.camunda.migration.data.impl.clients.C8Client;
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
  public void shouldAddListenerToBpmnXmlFiles() throws IOException {
    // given
    Path file = writeModel("process.xml",
        Bpmn.createExecutableProcess("process").startEvent("start").endEvent().done());

    // when
    BpmnModelInstance result = readModel(deployedContent(file));

    // then
    assertThat(listenerTypes(result, "start")).containsExactly("migrator");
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
  public void shouldInsertMigratorListenerBeforeExistingEndListeners() throws IOException {
    // given
    BpmnModelInstance model = Bpmn.createExecutableProcess("process")
        .startEvent("start")
        .zeebeEndExecutionListener("audit")
        .zeebeEndExecutionListener("metrics")
        .endEvent()
        .done();
    Path file = writeModel("process.bpmn", model);

    // when
    BpmnModelInstance result = readModel(deployedContent(file));

    // then
    assertThat(listenerTypes(result, "start")).containsExactly("migrator", "audit", "metrics");
  }

  @Test
  public void shouldKeepStartListenerBeforeMigratorAndEndListeners() throws IOException {
    // given
    BpmnModelInstance model = Bpmn.createExecutableProcess("process")
        .startEvent("start")
        .zeebeStartExecutionListener("otherStart")
        .zeebeEndExecutionListener("audit")
        .endEvent()
        .done();
    Path file = writeModel("process.bpmn", model);

    // when
    BpmnModelInstance result = readModel(deployedContent(file));

    // then
    assertThat(listenerTypes(result, "start")).containsExactly("otherStart", "migrator", "audit");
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
    Path configFile = tempDir.resolve("config.xml");
    Files.writeString(configFile, "<configuration><setting/></configuration>");
    Path otherDefinitionsFile = tempDir.resolve("other-definitions.xml");
    Files.writeString(otherDefinitionsFile, "<definitions xmlns=\"urn:example\"><configuration/></definitions>");
    Path formFile = tempDir.resolve("form.form");
    Files.writeString(formFile, "{}");

    // when
    Map<String, byte[]> contents = autoDeployer.readResourcesWithMigratorListener(
        Set.of(dmnFile, configFile, otherDefinitionsFile, formFile));

    // then
    assertThat(contents).containsOnlyKeys(
        dmnFile.toString(), configFile.toString(), otherDefinitionsFile.toString(), formFile.toString());
    assertThat(contents.get(dmnFile.toString())).isEqualTo(Files.readAllBytes(dmnFile));
    assertThat(contents.get(configFile.toString())).isEqualTo(Files.readAllBytes(configFile));
    assertThat(contents.get(otherDefinitionsFile.toString())).isEqualTo(Files.readAllBytes(otherDefinitionsFile));
    assertThat(contents.get(formFile.toString())).isEqualTo(Files.readAllBytes(formFile));
  }

  @Test
  public void shouldDeployMalformedNonBpmnXmlUnchanged() throws Exception {
    // given
    Path truncatedXml = tempDir.resolve("truncated.xml");
    Files.writeString(truncatedXml, "<configuration");
    Path malformedComment = tempDir.resolve("malformed-comment.xml");
    Files.writeString(malformedComment, "<!-- unterminated");
    Path plainText = tempDir.resolve("plain-text.xml");
    Files.writeString(plainText, "This is not XML");
    RecordingC8Client client = configureDeployment(true);

    // when
    autoDeployer.deploy();

    // then
    assertThat(client.byteResources)
        .containsOnlyKeys(truncatedXml.toString(), malformedComment.toString(), plainText.toString());
    assertThat(client.byteResources.get(truncatedXml.toString())).isEqualTo(Files.readAllBytes(truncatedXml));
    assertThat(client.byteResources.get(malformedComment.toString())).isEqualTo(Files.readAllBytes(malformedComment));
    assertThat(client.byteResources.get(plainText.toString())).isEqualTo(Files.readAllBytes(plainText));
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

  @Test
  public void shouldFailOnMalformedBpmnXmlFile() throws IOException {
    // given
    Path file = tempDir.resolve("invalid.xml");
    Files.writeString(file, "<definitions xmlns=\"http://www.omg.org/spec/BPMN/20100524/MODEL\">");

    // when / then
    assertThatThrownBy(() -> autoDeployer.readResourcesWithMigratorListener(Set.of(file)))
        .hasMessageContaining("Failed to add migrator execution listener to BPMN file: " + file);
  }

  @Test
  public void shouldDeployTransformedResourcesWhenOptionIsEnabled() throws Exception {
    // given
    Path file = writeModel("process.bpmn",
        Bpmn.createExecutableProcess("process").startEvent("start").endEvent().done());
    byte[] originalContent = Files.readAllBytes(file);
    RecordingC8Client client = configureDeployment(true);

    // when
    autoDeployer.deploy();

    // then
    assertThat(client.byteResources).containsOnlyKeys(file.toString());
    assertThat(listenerTypes(readModel(client.byteResources.get(file.toString())), "start"))
        .containsExactly("migrator");
    assertThat(client.fileResources).isNull();
    assertThat(Files.readAllBytes(file)).isEqualTo(originalContent);
  }

  @Test
  public void shouldDeployOriginalResourcesWhenOptionIsNotConfigured() throws Exception {
    // given
    Path file = writeModel("process.bpmn",
        Bpmn.createExecutableProcess("process").startEvent("start").endEvent().done());
    byte[] originalContent = Files.readAllBytes(file);
    RecordingC8Client client = configureDeployment(null);

    // when
    autoDeployer.deploy();

    // then
    assertThat(client.fileResources).containsExactly(file);
    assertThat(client.byteResources).isNull();
    assertThat(Files.readAllBytes(file)).isEqualTo(originalContent);
  }

  @Test
  public void shouldNotDeployResourcesWhenBpmnCannotBeParsed() throws Exception {
    // given
    Path file = tempDir.resolve("invalid.bpmn");
    Files.writeString(file, "<bpmn></bpmn>");
    RecordingC8Client client = configureDeployment(true);

    // when / then
    assertThatThrownBy(autoDeployer::deploy)
        .hasMessageContaining("Failed to add migrator execution listener to BPMN file: " + file);
    assertThat(client.fileResources).isNull();
    assertThat(client.byteResources).isNull();
  }

  protected RecordingC8Client configureDeployment(Boolean autoAddMigratorListener) throws Exception {
    C8Properties c8Properties = new C8Properties();
    c8Properties.setDeploymentDir(tempDir.toString());
    if (autoAddMigratorListener != null) {
      c8Properties.setAutoAddMigratorListener(autoAddMigratorListener);
    }
    migratorProperties.setC8(c8Properties);

    RecordingC8Client client = new RecordingC8Client();
    Field field = AutoDeployer.class.getDeclaredField("c8Client");
    field.setAccessible(true);
    field.set(autoDeployer, client);
    return client;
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

  protected static class RecordingC8Client extends C8Client {

    protected Set<Path> fileResources;
    protected Map<String, byte[]> byteResources;

    @Override
    public void deployResources(Set<Path> models) {
      fileResources = models;
    }

    @Override
    public void deployResources(Map<String, byte[]> resources) {
      byteResources = resources;
    }
  }
}
