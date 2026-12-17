/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter;

import static io.camunda.migration.diagram.converter.NamespaceUri.BPMN;
import static io.camunda.migration.diagram.converter.bpmn.BpmnTestcaseUtils.wrapSnippetInProcess;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.camunda.migration.diagram.converter.DiagramCheckResult.VisitorErrorGroup;
import io.camunda.migration.diagram.converter.visitor.AbstractFilteringVisitor;
import io.camunda.migration.diagram.converter.visitor.DomElementVisitor;
import java.util.List;
import org.camunda.bpm.model.bpmn.BpmnModelInstance;
import org.camunda.bpm.model.xml.instance.DomElement;
import org.junit.jupiter.api.Test;

class VisitorErrorResultTest {
  private static final String FILTERING_ERROR_MESSAGE = "Filtering visitor failed";
  private static final String DIRECT_ERROR_MESSAGE = "Direct visitor failed";
  private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

  @Test
  void shouldGroupVisitorErrorsAndSerializeTheirDetails() {
    BpmnModelInstance modelInstance =
        wrapSnippetInProcess(
            """
            <bpmn:serviceTask id="TaskA" />
            <bpmn:serviceTask id="TaskB" />
            """);
    FailingFilteringVisitor filteringVisitor = new FailingFilteringVisitor();
    FailingDirectVisitor directVisitor = new FailingDirectVisitor();
    DiagramConverter converter =
        new DiagramConverter(
            List.of(filteringVisitor, filteringVisitor, directVisitor, directVisitor),
            List.of(),
            new NotificationService.NoopNotificationService());

    DiagramCheckResult result =
        converter.check(
            "visitor-errors.bpmn", modelInstance, ConverterPropertiesFactory.getInstance().get());

    assertThat(result.getErrors()).hasSize(4);
    assertThat(result.getErrors()).allSatisfy(group -> assertThat(group.getDetails()).hasSize(2));
    assertThat(result.getErrors())
        .extracting(VisitorErrorGroup::getVisitorName)
        .containsExactlyInAnyOrder(
            FailingFilteringVisitor.class.getName(),
            FailingFilteringVisitor.class.getName(),
            FailingDirectVisitor.class.getName(),
            FailingDirectVisitor.class.getName());

    VisitorErrorGroup filteringErrorForTaskA =
        result.getErrors().stream()
            .filter(group -> group.getVisitorName().equals(FailingFilteringVisitor.class.getName()))
            .filter(group -> group.getBpmnElement().contains("TaskA"))
            .findFirst()
            .orElseThrow();
    assertThat(filteringErrorForTaskA.getBpmnElement()).contains("serviceTask", "TaskA");
    assertThat(filteringErrorForTaskA.getElementTree())
        .isEqualTo("definitions -> bpmn:process (process) -> bpmn:serviceTask (TaskA)");
    assertThat(filteringErrorForTaskA.getDetails())
        .extracting(DiagramCheckResult.VisitorErrorDetail::getMessage)
        .containsExactly(FILTERING_ERROR_MESSAGE, FILTERING_ERROR_MESSAGE);
    assertThat(filteringErrorForTaskA.getDetails().getFirst().getStacktrace())
        .contains("IllegalStateException: " + FILTERING_ERROR_MESSAGE);

    VisitorErrorGroup directErrorForTaskB =
        result.getErrors().stream()
            .filter(group -> group.getVisitorName().equals(FailingDirectVisitor.class.getName()))
            .filter(group -> group.getBpmnElement().contains("TaskB"))
            .findFirst()
            .orElseThrow();
    assertThat(directErrorForTaskB.getDetails())
        .extracting(DiagramCheckResult.VisitorErrorDetail::getMessage)
        .containsExactly(DIRECT_ERROR_MESSAGE, DIRECT_ERROR_MESSAGE);
    assertThat(directErrorForTaskB.getDetails().getFirst().getStacktrace())
        .contains("IllegalStateException: " + DIRECT_ERROR_MESSAGE);

    JsonNode serializedResult = OBJECT_MAPPER.valueToTree(List.of(result)).get(0);
    JsonNode serializedErrors = serializedResult.path("errors");
    assertThat(serializedErrors.isArray()).isTrue();
    assertThat(serializedErrors).hasSize(4);
    JsonNode serializedGroup = serializedErrors.get(0);
    assertThat(serializedGroup.hasNonNull("bpmnElement")).isTrue();
    assertThat(serializedGroup.hasNonNull("elementTree")).isTrue();
    assertThat(serializedGroup.hasNonNull("visitorName")).isTrue();
    assertThat(serializedGroup.path("details").get(0).path("message").asText())
        .isEqualTo(FILTERING_ERROR_MESSAGE);
    assertThat(serializedGroup.path("details").get(0).path("stacktrace").asText())
        .contains("IllegalStateException: " + FILTERING_ERROR_MESSAGE);
  }

  private static boolean isServiceTask(DomElementVisitorContext context) {
    DomElement element = context.getElement();
    return BPMN.equals(element.getNamespaceURI()) && "serviceTask".equals(element.getLocalName());
  }

  private static class FailingFilteringVisitor extends AbstractFilteringVisitor {
    @Override
    protected void visitFilteredElement(DomElementVisitorContext context) {
      throw new IllegalStateException(FILTERING_ERROR_MESSAGE);
    }

    @Override
    protected boolean canVisit(DomElementVisitorContext context) {
      return isServiceTask(context);
    }
  }

  private static class FailingDirectVisitor implements DomElementVisitor {
    @Override
    public void visit(DomElementVisitorContext context) {
      if (isServiceTask(context)) {
        throw new IllegalStateException(DIRECT_ERROR_MESSAGE);
      }
    }
  }
}
