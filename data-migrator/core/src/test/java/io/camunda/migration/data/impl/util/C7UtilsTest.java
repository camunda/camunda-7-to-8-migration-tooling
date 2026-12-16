/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl.util;

import static org.assertj.core.api.Assertions.assertThat;

import io.camunda.migration.data.impl.model.FlowNode;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.Map;
import org.camunda.bpm.engine.runtime.ActivityInstance;
import org.camunda.bpm.engine.runtime.TransitionInstance;
import org.junit.jupiter.api.Test;

class C7UtilsTest {

  @Test
  void shouldSelectFirstDescendantInActivationOrder() {
    // given
    ActivityInstance firstTreeChild = activityInstance("first", new ActivityInstance[0]);
    ActivityInstance secondTreeChild = activityInstance("second", new ActivityInstance[0]);
    ActivityInstance subprocess = activityInstance("subprocess",
        new ActivityInstance[] {firstTreeChild, secondTreeChild});
    Map<String, FlowNode> activationOrder = new LinkedHashMap<>();
    activationOrder.put("second", new FlowNode("task2", "subprocess"));
    activationOrder.put("first", new FlowNode("task1", "subprocess"));

    // when
    String activationId =
        C7Utils.findFirstActivatableActivityInstanceId(subprocess, activationOrder, flowNode -> true);

    // then
    assertThat(activationId).isEqualTo("second");
  }

  @Test
  void shouldSkipDescendantsThatAreNotActivatable() {
    // given
    ActivityInstance firstTreeChild = activityInstance("first", new ActivityInstance[0]);
    ActivityInstance secondTreeChild = activityInstance("second", new ActivityInstance[0]);
    ActivityInstance subprocess = activityInstance("subprocess",
        new ActivityInstance[] {firstTreeChild, secondTreeChild});
    Map<String, FlowNode> activationOrder = new LinkedHashMap<>();
    activationOrder.put("first", new FlowNode("gateway", "subprocess", true));
    activationOrder.put("second", new FlowNode("task2", "subprocess"));

    // when
    String activationId = C7Utils.findFirstActivatableActivityInstanceId(
        subprocess, activationOrder, flowNode -> !flowNode.isJoiningParallelGateway());

    // then
    assertThat(activationId).isEqualTo("second");
  }

  @Test
  void shouldFindFirstActivatableAcrossAllScopesInActivationOrder() {
    // given
    Map<String, FlowNode> activationOrder = new LinkedHashMap<>();
    activationOrder.put("outside", new FlowNode("destinationOutside", null));
    activationOrder.put("inside", new FlowNode("destinationInside", null));

    // when
    String activationId = C7Utils.findFirstActivatableActivityInstanceId(
        activationOrder, flowNode -> flowNode.activityId().startsWith("destination"));

    // then
    assertThat(activationId).isEqualTo("outside");
  }

  protected ActivityInstance activityInstance(String id, ActivityInstance[] children) {
    return (ActivityInstance) Proxy.newProxyInstance(
        ActivityInstance.class.getClassLoader(),
        new Class<?>[] {ActivityInstance.class},
        (proxy, method, args) -> switch (method.getName()) {
          case "getId" -> id;
          case "getChildActivityInstances" -> children;
          case "getChildTransitionInstances" -> new TransitionInstance[0];
          default -> null;
        });
  }
}
