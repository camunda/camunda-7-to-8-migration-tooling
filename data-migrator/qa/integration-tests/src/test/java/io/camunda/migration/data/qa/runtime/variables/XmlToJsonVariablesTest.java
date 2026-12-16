/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.qa.runtime.variables;

import static io.camunda.process.test.api.assertions.ProcessInstanceSelectors.byProcessId;
import static org.camunda.bpm.engine.variable.Variables.SerializationDataFormats.XML;

import io.camunda.migration.data.qa.runtime.RuntimeMigrationAbstractTest;
import io.camunda.process.test.api.CamundaAssert;
import java.util.List;
import java.util.Map;
import org.camunda.bpm.engine.variable.Variables;
import org.camunda.bpm.engine.variable.value.ObjectValue;
import org.camunda.spin.plugin.variable.SpinValues;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

@TestPropertySource(properties = {
    "camunda.migrator.interceptors[0].class-name=io.camunda.migration.data.impl.interceptor.XmlToJsonVariableTransformer"
})
public class XmlToJsonVariablesTest extends RuntimeMigrationAbstractTest {

  @Test
  public void shouldConvertXmlObjectVariableToJson() {
    // given
    deployer.deployProcessInC7AndC8("simpleProcess.bpmn");
    var processInstance = runtimeService.startProcessInstanceByKey("simpleProcess");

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
    runtimeMigrator.start();

    // then
    CamundaAssert.assertThat(byProcessId("simpleProcess"))
        .hasVariable("var", Map.of("xmlSerializable", Map.of(
            "booleanProperty", "true",
            "intProperty", "42",
            "stringProperty", "a String")));
  }

  @Test
  public void shouldConvertSpinXmlVariableToJson() {
    // given
    deployer.deployProcessInC7AndC8("simpleProcess.bpmn");
    var processInstance = runtimeService.startProcessInstanceByKey("simpleProcess");

    String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
        + "<customer xmlns=\"http://camunda.org/example\" name=\"Jonny\">"
        + "<address><street>12 High Street</street><postCode>1234</postCode></address>"
        + "<phone>111</phone><phone>222</phone>"
        + "</customer>";
    runtimeService.setVariable(processInstance.getId(), "var", SpinValues.xmlValue(xml).create());

    // when
    runtimeMigrator.start();

    // then
    CamundaAssert.assertThat(byProcessId("simpleProcess"))
        .hasVariable("var", Map.of("customer", Map.of(
            "@name", "Jonny",
            "address", Map.of("street", "12 High Street", "postCode", "1234"),
            "phone", List.of("111", "222"))));
  }
}
