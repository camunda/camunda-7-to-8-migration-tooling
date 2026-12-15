/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.code.recipes.external;

import io.camunda.migration.code.recipes.utils.RecipeUtils;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.openrewrite.java.tree.Flag;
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
    return hasCallbackSignature(method.getMethodType());
  }

  private static boolean hasCallbackSignature(JavaType.Method type) {
    if (type == null
        || !"execute".equals(type.getName())
        || type.hasFlags(Flag.Static)
        || type.getReturnType() != JavaType.Primitive.Void) {
      return false;
    }
    List<JavaType> parameterTypes = type.getParameterTypes();
    return parameterTypes.size() == 2
        && TypeUtils.isOfClassType(parameterTypes.get(0), EXTERNAL_TASK)
        && TypeUtils.isOfClassType(parameterTypes.get(1), EXTERNAL_TASK_SERVICE);
  }

  /**
   * Returns {@code true} if a supertype that survives cleanup still requires the callback. Cleanup
   * only removes a class's direct {@code ExternalTaskHandler} edge, so custom subinterfaces,
   * independent interfaces declaring the same signature, unmodified handler superclasses, and
   * abstract superclass declarations remain contracts the worker must keep implementing.
   */
  static boolean isRequiredBySurvivingSupertype(
      Iterable<? extends JavaType> supertypes, Set<String> cleanedSourceTypes) {
    Set<String> visited = new HashSet<>();
    for (JavaType supertype : supertypes) {
      if (requiresCallback(supertype, cleanedSourceTypes, visited)) {
        return true;
      }
    }
    return false;
  }

  private static boolean requiresCallback(
      JavaType type, Set<String> cleanedSourceTypes, Set<String> visited) {
    if (!(type instanceof JavaType.FullyQualified fq)
        || TypeUtils.isOfClassType(fq, EXTERNAL_TASK_HANDLER)
        || !visited.add(fq.getFullyQualifiedName())) {
      return false;
    }
    boolean isInterface = fq.getKind() == JavaType.FullyQualified.Kind.Interface;
    if (isInterface && RecipeUtils.isAssignableTo(fq, EXTERNAL_TASK_HANDLER)) {
      return true;
    }
    boolean directHandlerEdge =
        fq.getInterfaces().stream()
            .anyMatch(iface -> TypeUtils.isOfClassType(iface, EXTERNAL_TASK_HANDLER));
    if (!isInterface
        && directHandlerEdge
        && !cleanedSourceTypes.contains(fq.getFullyQualifiedName())) {
      return true;
    }
    for (JavaType.Method declared : fq.getMethods()) {
      if (hasCallbackSignature(declared)
          && (isInterface || declared.hasFlags(Flag.Abstract))) {
        return true;
      }
    }
    if (!isInterface && requiresCallback(fq.getSupertype(), cleanedSourceTypes, visited)) {
      return true;
    }
    for (JavaType.FullyQualified iface : fq.getInterfaces()) {
      if (requiresCallback(iface, cleanedSourceTypes, visited)) {
        return true;
      }
    }
    return false;
  }
}
