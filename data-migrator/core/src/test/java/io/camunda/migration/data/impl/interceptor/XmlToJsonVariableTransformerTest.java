/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl.interceptor;

import static io.camunda.migration.data.impl.logging.VariableServiceLogs.XML_TO_JSON_CONVERSION_ERROR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.camunda.bpm.engine.variable.Variables.SerializationDataFormats.JSON;
import static org.camunda.bpm.engine.variable.Variables.SerializationDataFormats.XML;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.migration.data.exception.VariableInterceptorException;
import io.camunda.migration.data.interceptor.VariableContext;
import java.util.List;
import java.util.Map;
import org.camunda.bpm.engine.impl.persistence.entity.HistoricVariableInstanceEntity;
import org.camunda.bpm.engine.impl.persistence.entity.VariableInstanceEntity;
import org.camunda.bpm.engine.variable.Variables;
import org.camunda.bpm.engine.variable.value.TypedValue;
import org.camunda.spin.plugin.variable.SpinValues;
import org.junit.jupiter.api.Test;

class XmlToJsonVariableTransformerTest {

  static final String XML_DOCUMENT = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
      + "<customer xmlns=\"http://camunda.org/example\" xmlns:ex=\"http://camunda.org/ex\" name=\"Jonny\">"
      + "<address><street>12 High Street</street><ex:postCode>1234</ex:postCode></address>"
      + "<phone>111</phone><phone type=\"mobile\">222</phone>"
      + "<note><![CDATA[a < b]]></note>"
      + "<empty/>"
      + "</customer>";

  static final Map<String, Object> EXPECTED_JSON = Map.of("customer", Map.of(
      "@name", "Jonny",
      "address", Map.of("street", "12 High Street", "postCode", "1234"),
      "phone", List.of("111", Map.of("@type", "mobile", "#text", "222")),
      "note", "a < b",
      "empty", ""));

  protected XmlToJsonVariableTransformer transformer = new XmlToJsonVariableTransformer();

  @Test
  void shouldConvertXmlObjectVariableToMapForRuntime() {
    VariableContext context = runtimeContext(xmlObjectValue(XML_DOCUMENT));

    transformer.execute(context);

    assertThat(context.getC8Value()).isEqualTo(EXPECTED_JSON);
  }

  @Test
  void shouldConvertSpinXmlVariableToMapForRuntime() {
    VariableContext context = runtimeContext(SpinValues.xmlValue(XML_DOCUMENT).create());

    transformer.execute(context);

    assertThat(context.getC8Value()).isEqualTo(EXPECTED_JSON);
  }

  @Test
  void shouldConvertXmlVariableToJsonStringForHistory() throws Exception {
    VariableContext context = historyContext(SpinValues.xmlValue(XML_DOCUMENT).create());

    transformer.execute(context);

    assertThat(context.getC8Value()).isInstanceOf(String.class);
    assertThat(new ObjectMapper().readValue((String) context.getC8Value(), new TypeReference<Map<String, Object>>() {}))
        .isEqualTo(EXPECTED_JSON);
  }

  @Test
  void shouldApplyConfiguredProperties() {
    transformer.setIncludeRootElement(false);
    transformer.setAttributePrefix("");
    transformer.setTextKey("value");
    VariableContext context = runtimeContext(xmlObjectValue("<phone type=\"mobile\">222</phone>"));

    transformer.execute(context);

    assertThat(context.getC8Value()).isEqualTo(Map.of("type", "mobile", "value", "222"));
  }

  @Test
  void shouldNotChangeNonXmlVariables() {
    VariableContext jsonObject = runtimeContext(
        Variables.serializedObjectValue("{\"a\":1}").serializationDataFormat(JSON).create());
    VariableContext spinJson = runtimeContext(SpinValues.jsonValue("{\"a\":1}").create());
    jsonObject.setC8Value("unchanged");
    spinJson.setC8Value("unchanged");

    transformer.execute(jsonObject);
    transformer.execute(spinJson);

    assertThat(jsonObject.getC8Value()).isEqualTo("unchanged");
    assertThat(spinJson.getC8Value()).isEqualTo("unchanged");
  }

  @Test
  void shouldFailForMalformedXml() {
    VariableContext context = runtimeContext(xmlObjectValue("<customer><name>Jonny</customer>"));

    assertThatThrownBy(() -> transformer.execute(context))
        .isInstanceOf(VariableInterceptorException.class)
        .hasMessage(XML_TO_JSON_CONVERSION_ERROR);
  }

  @Test
  void shouldRejectDoctypeDeclarations() {
    String xxe = "<?xml version=\"1.0\"?><!DOCTYPE foo [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>"
        + "<foo>&xxe;</foo>";
    VariableContext context = runtimeContext(xmlObjectValue(xxe));

    assertThatThrownBy(() -> transformer.execute(context))
        .isInstanceOf(VariableInterceptorException.class)
        .hasMessage(XML_TO_JSON_CONVERSION_ERROR);
  }

  @Test
  void shouldRejectAttributesThatMapToTheSameJsonKey() {
    String xml = "<item xmlns:a=\"urn:a\" xmlns:b=\"urn:b\" a:id=\"first\" b:id=\"second\"/>";
    VariableContext context = runtimeContext(xmlObjectValue(xml));

    assertThatThrownBy(() -> transformer.execute(context))
        .isInstanceOf(VariableInterceptorException.class)
        .hasMessage(XML_TO_JSON_CONVERSION_ERROR);
  }

  @Test
  void shouldRejectAttributeAndChildThatMapToTheSameJsonKey() {
    transformer.setAttributePrefix("");
    VariableContext context = runtimeContext(xmlObjectValue("<item value=\"attribute\"><value>child</value></item>"));

    assertThatThrownBy(() -> transformer.execute(context))
        .isInstanceOf(VariableInterceptorException.class)
        .hasMessage(XML_TO_JSON_CONVERSION_ERROR);
  }

  @Test
  void shouldRejectMixedTextWhenTextKeyCollidesWithChildElement() {
    transformer.setTextKey("value");
    VariableContext context = runtimeContext(
        xmlObjectValue("<item>label<value><amount>42</amount></value></item>"));

    assertThatThrownBy(() -> transformer.execute(context))
        .isInstanceOf(VariableInterceptorException.class)
        .hasMessage(XML_TO_JSON_CONVERSION_ERROR);
  }

  @Test
  void shouldRejectMixedTextWhenTextKeyCollidesWithAttribute() {
    transformer.setTextKey("@value");
    VariableContext context = runtimeContext(xmlObjectValue("<item value=\"attribute\">label</item>"));

    assertThatThrownBy(() -> transformer.execute(context))
        .isInstanceOf(VariableInterceptorException.class)
        .hasMessage(XML_TO_JSON_CONVERSION_ERROR);
  }

  protected static TypedValue xmlObjectValue(String xml) {
    return Variables.serializedObjectValue(xml).serializationDataFormat(XML).objectTypeName("Customer").create();
  }

  protected static VariableContext runtimeContext(TypedValue value) {
    return new VariableContext(new VariableInstanceEntity() {
      @Override
      public String getName() {
        return "var";
      }

      @Override
      public TypedValue getTypedValue(boolean deserializeValue) {
        return value;
      }
    });
  }

  protected static VariableContext historyContext(TypedValue value) {
    return new VariableContext(new HistoricVariableInstanceEntity() {
      @Override
      public String getName() {
        return "var";
      }

      @Override
      public TypedValue getTypedValue(boolean deserializeValue) {
        return value;
      }
    });
  }
}
