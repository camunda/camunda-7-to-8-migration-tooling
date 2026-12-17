/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl.util;

import io.camunda.zeebe.model.bpmn.BpmnModelInstance;
import io.camunda.zeebe.model.bpmn.instance.ExtensionElements;
import io.camunda.zeebe.model.bpmn.instance.Process;
import io.camunda.zeebe.model.bpmn.instance.StartEvent;
import io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeExecutionListener;
import io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeExecutionListenerEventType;
import io.camunda.zeebe.model.bpmn.instance.zeebe.ZeebeExecutionListeners;
import java.util.ArrayList;
import java.util.List;

/**
 * Adds the migrator execution listener to Camunda 8 BPMN models.
 */
public class MigratorListenerUtils {

  /**
   * Adds an {@code end} execution listener of the given job type to every process-level start
   * event (the start events checked by the runtime validation) that does not already have a
   * listener of that type.
   *
   * @return the IDs of the start events the listener was added to
   */
  public static List<String> addMigratorListener(BpmnModelInstance modelInstance, String jobType) {
    List<String> modifiedStartEventIds = new ArrayList<>();
    for (StartEvent startEvent : modelInstance.getModelElementsByType(StartEvent.class)) {
      if (startEvent.getParentElement() instanceof Process && !hasListenerOfType(startEvent, jobType)) {
        ZeebeExecutionListeners listeners = getOrCreateExecutionListeners(modelInstance, startEvent);
        ZeebeExecutionListener listener = modelInstance.newInstance(ZeebeExecutionListener.class);
        listener.setEventType(ZeebeExecutionListenerEventType.end);
        listener.setType(jobType);
        addListenerBeforeFirstEndListener(listeners, listener);
        modifiedStartEventIds.add(startEvent.getId());
      }
    }
    return modifiedStartEventIds;
  }

  protected static void addListenerBeforeFirstEndListener(
      ZeebeExecutionListeners listeners, ZeebeExecutionListener listener) {
    List<ZeebeExecutionListener> existingListeners = List.copyOf(listeners.getExecutionListeners());
    for (int i = 0; i < existingListeners.size(); i++) {
      if (existingListeners.get(i).getEventType() == ZeebeExecutionListenerEventType.end) {
        listeners.insertElementAfter(listener, i == 0 ? null : existingListeners.get(i - 1));
        return;
      }
    }
    listeners.addChildElement(listener);
  }

  protected static boolean hasListenerOfType(StartEvent startEvent, String jobType) {
    ZeebeExecutionListeners listeners = startEvent.getSingleExtensionElement(ZeebeExecutionListeners.class);
    return listeners != null && listeners.getExecutionListeners()
        .stream()
        .anyMatch(listener -> jobType.equals(listener.getType()));
  }

  protected static ZeebeExecutionListeners getOrCreateExecutionListeners(BpmnModelInstance modelInstance,
                                                                         StartEvent startEvent) {
    ZeebeExecutionListeners listeners = startEvent.getSingleExtensionElement(ZeebeExecutionListeners.class);
    if (listeners != null) {
      return listeners;
    }

    ExtensionElements extensionElements = startEvent.getExtensionElements();
    if (extensionElements == null) {
      extensionElements = modelInstance.newInstance(ExtensionElements.class);
      startEvent.setExtensionElements(extensionElements);
    }
    return extensionElements.addExtensionElement(ZeebeExecutionListeners.class);
  }
}
