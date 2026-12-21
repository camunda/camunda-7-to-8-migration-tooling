/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.qa.history.entity.variables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.camunda.bpm.engine.variable.Variables.SerializationDataFormats.XML;

import io.camunda.migration.data.qa.extension.HistoryMigrationExtension;
import io.camunda.migration.data.qa.history.HistoryMigrationAbstractTest;
import io.camunda.search.entities.VariableEntity;
import java.util.List;
import org.camunda.bpm.engine.runtime.ProcessInstance;
import org.camunda.bpm.engine.variable.Variables;
import org.camunda.bpm.engine.variable.value.ObjectValue;
import org.camunda.spin.plugin.variable.SpinValues;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {
    "camunda.migrator.interceptors[0].class-name=io.camunda.migration.data.impl.interceptor.XmlToJsonVariableTransformer"
})
public class HistoryXmlToJsonVariableTest extends HistoryMigrationAbstractTest {

  @RegisterExtension
  HistoryMigrationExtension historyMigration = new HistoryMigrationExtension();

  @Test
  public void shouldConvertXmlObjectVariableToJson() {
    // given
    deployer.deployCamunda7Process("simpleProcess.bpmn");
    ProcessInstance processInstance = runtimeService.startProcessInstanceByKey("simpleProcess");

    String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?>"
        + "<xmlSerializable>"
        + "<booleanProperty>true</booleanProperty>"
        + "<intProperty>42</intProperty>"
        + "<stringProperty>a String</stringProperty>"
        + "</xmlSerializable>";
    ObjectValue objectValue = Variables.serializedObjectValue(xml)
        .serializationDataFormat(XML)
        .objectTypeName("io.camunda.migration.data.qa.runtime.variables.XmlSerializable")
        .create();
    runtimeService.setVariable(processInstance.getId(), "var", objectValue);

    // when
    historyMigration.getMigrator().migrate();

    // then
    List<VariableEntity> variables = historyMigration.searchHistoricVariables("var");
    assertThat(variables).hasSize(1);
    assertThat(variables.getFirst().value()).isEqualTo(
        "{\"xmlSerializable\":{\"booleanProperty\":\"true\",\"intProperty\":\"42\",\"stringProperty\":\"a String\"}}");
  }

  @Test
  public void shouldConvertSpinXmlVariableToJson() {
    // given
    deployer.deployCamunda7Process("simpleProcess.bpmn");
    ProcessInstance processInstance = runtimeService.startProcessInstanceByKey("simpleProcess");

    String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
        + "<customer xmlns=\"http://camunda.org/example\" name=\"Jonny\">"
        + "<address><street>12 High Street</street><postCode>1234</postCode></address>"
        + "<phone>111</phone><phone>222</phone>"
        + "</customer>";
    runtimeService.setVariable(processInstance.getId(), "var", SpinValues.xmlValue(xml).create());

    // when
    historyMigration.getMigrator().migrate();

    // then
    List<VariableEntity> variables = historyMigration.searchHistoricVariables("var");
    assertThat(variables).hasSize(1);
    assertThat(variables.getFirst().value()).isEqualTo(
        "{\"customer\":{\"@name\":\"Jonny\",\"address\":{\"street\":\"12 High Street\",\"postCode\":\"1234\"},"
            + "\"phone\":[\"111\",\"222\"]}}");
  }
}
