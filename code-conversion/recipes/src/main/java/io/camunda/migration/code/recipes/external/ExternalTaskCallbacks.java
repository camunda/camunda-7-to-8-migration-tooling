/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.code.recipes.external;

import java.util.List;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;

/** Identifies the Camunda 7 {@code ExternalTaskHandler} callback in a worker class. */
final class ExternalTaskCallbacks {

  static final String EXTERNAL_TASK_HANDLER = "org.camunda.bpm.client.task.ExternalTaskHandler";
  static final String EXTERNAL_TASK = "org.camunda.bpm.client.task.ExternalTask";
  static final String EXTERNAL_TASK_SERVICE = "org.camunda.bpm.client.task.ExternalTaskService";

  private ExternalTaskCallbacks() {}

  /**
   * Returns {@code true} only for {@code void execute(ExternalTask, ExternalTaskService)}, so
   * unrelated {@code execute} overloads are not treated as the callback.
   */
  static boolean isCallback(J.MethodDeclaration method) {
    if (!"execute".equals(method.getSimpleName()) || method.hasModifier(J.Modifier.Type.Static)) {
      return false;
    }
    JavaType.Method type = method.getMethodType();
    if (type == null || type.getReturnType() != JavaType.Primitive.Void) {
      return false;
    }
    List<JavaType> parameterTypes = type.getParameterTypes();
    return parameterTypes.size() == 2
        && TypeUtils.isOfClassType(parameterTypes.get(0), EXTERNAL_TASK)
        && TypeUtils.isOfClassType(parameterTypes.get(1), EXTERNAL_TASK_SERVICE);
  }
}
