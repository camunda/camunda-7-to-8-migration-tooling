/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.conversion;

import static io.camunda.migration.diagram.converter.BpmnElementFactory.getExtensionElements;
import static io.camunda.migration.diagram.converter.NamespaceUri.ZEEBE;

import io.camunda.migration.diagram.converter.convertible.UserTaskConvertible;
import io.camunda.migration.diagram.converter.convertible.UserTaskConvertible.ZeebeTaskListener;
import io.camunda.migration.diagram.converter.convertible.UserTaskConvertible.ZeebeTaskListener.ZeebeTaskHeader;
import org.apache.commons.lang3.StringUtils;
import org.camunda.bpm.model.xml.instance.DomDocument;
import org.camunda.bpm.model.xml.instance.DomElement;

public class UserTaskConversion extends AbstractTypedConversion<UserTaskConvertible> {
  @Override
  protected void convertTyped(DomElement element, UserTaskConvertible convertible) {
    DomElement extensionElements = getExtensionElements(element);
    if (convertible.isZeebeUserTask()) {
      extensionElements.appendChild(createZeebeUserTask(element.getDocument()));
    }

    if (canAddAssignmentDefinition(convertible)) {
      extensionElements.appendChild(createAssignmentDefinition(element.getDocument(), convertible));
    }
    if (canAddTaskSchedule(convertible)) {
      extensionElements.appendChild(createTaskSchedule(element.getDocument(), convertible));
    }
    if (StringUtils.isNotBlank(convertible.getZeebeUserTaskPriority())) {
      extensionElements.appendChild(createPriorityDefinition(element.getDocument(), convertible));
    }
    if (hasTaskListeners(convertible)) {
      DomElement listenersRoot = createTaskListeners(extensionElements);
      for (ZeebeTaskListener listener : convertible.getZeebeTaskListeners()) {
        createTaskListener(listenersRoot, listener);
      }
    }
  }

  private boolean hasTaskListeners(UserTaskConvertible convertible) {
    return convertible.getZeebeTaskListeners() != null
        && !convertible.getZeebeTaskListeners().isEmpty();
  }

  private DomElement createZeebeUserTask(DomDocument document) {
    return document.createElement(ZEEBE, "userTask");
  }

  private DomElement createTaskSchedule(DomDocument document, UserTaskConvertible convertible) {
    DomElement taskSchedule = document.createElement(ZEEBE, "taskSchedule");
    taskSchedule.setAttribute("dueDate", convertible.getZeebeTaskSchedule().getDueDate());
    taskSchedule.setAttribute("followUpDate", convertible.getZeebeTaskSchedule().getFollowUpDate());
    return taskSchedule;
  }

  private DomElement createPriorityDefinition(
      DomDocument document, UserTaskConvertible convertible) {
    DomElement priorityDefinition = document.createElement(ZEEBE, "priorityDefinition");
    priorityDefinition.setAttribute("priority", convertible.getZeebeUserTaskPriority());
    return priorityDefinition;
  }

  private boolean canAddTaskSchedule(UserTaskConvertible convertible) {
    return convertible.getZeebeTaskSchedule().getDueDate() != null
        || convertible.getZeebeTaskSchedule().getFollowUpDate() != null;
  }

  private DomElement createAssignmentDefinition(
      DomDocument document, UserTaskConvertible convertible) {
    DomElement assignmentDefinition = document.createElement(ZEEBE, "assignmentDefinition");
    assignmentDefinition.setAttribute(
        "assignee", convertible.getZeebeAssignmentDefinition().getAssignee());
    assignmentDefinition.setAttribute(
        "candidateGroups", convertible.getZeebeAssignmentDefinition().getCandidateGroups());
    assignmentDefinition.setAttribute(
        "candidateUsers", convertible.getZeebeAssignmentDefinition().getCandidateUsers());
    return assignmentDefinition;
  }

  private boolean canAddAssignmentDefinition(UserTaskConvertible convertible) {
    return convertible.getZeebeAssignmentDefinition().getAssignee() != null
        || convertible.getZeebeAssignmentDefinition().getCandidateGroups() != null
        || convertible.getZeebeAssignmentDefinition().getCandidateUsers() != null;
  }

  private void createTaskListener(DomElement listenerRoot, ZeebeTaskListener listener) {
    DomElement taskListenerDom = listenerRoot.getDocument().createElement(ZEEBE, "taskListener");
    taskListenerDom.setAttribute(ZEEBE, "eventType", listener.getEventType().c8name());
    taskListenerDom.setAttribute(ZEEBE, "type", listener.getListenerType());
    if (StringUtils.isNotBlank(listener.getRetries())) {
      taskListenerDom.setAttribute(ZEEBE, "retries", listener.getRetries());
    }
    if (!listener.getZeebeTaskHeaders().isEmpty()) {
      DomElement taskHeaders = taskListenerDom.getDocument().createElement(ZEEBE, "taskHeaders");
      for (ZeebeTaskHeader header : listener.getZeebeTaskHeaders()) {
        DomElement headerDom = taskHeaders.getDocument().createElement(ZEEBE, "header");
        headerDom.setAttribute("key", header.key());
        headerDom.setAttribute("value", header.value());
        taskHeaders.appendChild(headerDom);
      }
      taskListenerDom.appendChild(taskHeaders);
    }
    listenerRoot.appendChild(taskListenerDom);
  }

  private DomElement createTaskListeners(DomElement extensionElements) {
    DomElement listeners = extensionElements.getDocument().createElement(ZEEBE, "taskListeners");
    extensionElements.appendChild(listeners);
    return listeners;
  }

  @Override
  protected Class<UserTaskConvertible> type() {
    return UserTaskConvertible.class;
  }
}
