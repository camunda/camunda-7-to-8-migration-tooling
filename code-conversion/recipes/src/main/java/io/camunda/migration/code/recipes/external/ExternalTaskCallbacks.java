/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.code.recipes.external;

import io.camunda.migration.code.recipes.utils.RecipeUtils;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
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
    return isCallbackSignature(method.getMethodType());
  }

  private static boolean hasCallbackSignature(
      JavaType.Method type, Map<String, JavaType> bindings) {
    if (type == null
        || !"execute".equals(type.getName())
        || type.hasFlags(Flag.Static)
        || type.hasFlags(Flag.Private)
        || type.getReturnType() != JavaType.Primitive.Void) {
      return false;
    }
    List<JavaType> parameterTypes = type.getParameterTypes();
    return parameterTypes.size() == 2
        && TypeUtils.isOfClassType(resolve(parameterTypes.get(0), bindings), EXTERNAL_TASK)
        && TypeUtils.isOfClassType(
            resolve(parameterTypes.get(1), bindings), EXTERNAL_TASK_SERVICE);
  }

  /**
   * Returns {@code true} if a subtype in {@code subtypePackage} inherits the supertype method, so
   * its own declaration overrides it. Private methods and package-private class methods declared in
   * another package are not inherited; interface methods without {@code private} are public.
   */
  private static boolean isInheritedBy(
      JavaType.Method declared, JavaType.FullyQualified declaringType, String subtypePackage) {
    if (declared.hasFlags(Flag.Private)) {
      return false;
    }
    if (declaringType.getKind() == JavaType.FullyQualified.Kind.Interface
        || declared.hasFlags(Flag.Public)
        || declared.hasFlags(Flag.Protected)) {
      return true;
    }
    return declaringType.getPackageName().equals(subtypePackage);
  }

  /** Returns {@code true} if the method type is the callback signature. */
  static boolean isCallbackSignature(JavaType.Method type) {
    return hasCallbackSignature(type, Map.of());
  }

  /**
   * Replaces a type variable with its bound type argument, or with its erasure when the supertype is
   * used raw, so generic contracts are matched as the compiler would after substitution.
   */
  private static JavaType resolve(JavaType type, Map<String, JavaType> bindings) {
    Set<String> seen = new HashSet<>();
    while (type instanceof JavaType.GenericTypeVariable variable && seen.add(variable.getName())) {
      JavaType bound = bindings.get(variable.getName());
      if (bound == null) {
        bound = variable.getBounds().isEmpty() ? null : variable.getBounds().get(0);
      }
      if (bound == null) {
        return JavaType.ShallowClass.build("java.lang.Object");
      }
      type = bound;
    }
    return type;
  }

  private static Map<String, JavaType> bindingsOf(
      JavaType.FullyQualified type, Map<String, JavaType> outerBindings) {
    if (!(type instanceof JavaType.Parameterized parameterized)) {
      return Map.of();
    }
    List<JavaType> parameters = parameterized.getType().getTypeParameters();
    List<JavaType> arguments = parameterized.getTypeParameters();
    Map<String, JavaType> bindings = new HashMap<>();
    for (int i = 0; i < Math.min(parameters.size(), arguments.size()); i++) {
      if (parameters.get(i) instanceof JavaType.GenericTypeVariable variable) {
        bindings.put(variable.getName(), resolve(arguments.get(i), outerBindings));
      }
    }
    return bindings;
  }

  /**
   * Returns {@code true} if a supertype that survives cleanup still requires the callback. Cleanup
   * only removes a class's direct {@code ExternalTaskHandler} edge, so custom subinterfaces,
   * independent interfaces declaring the same signature (after type-argument substitution),
   * unmodified handler superclasses, and abstract superclass declarations remain contracts the
   * worker must keep implementing.
   */
  static boolean isRequiredBySurvivingSupertype(
      Iterable<? extends JavaType> supertypes,
      Set<String> cleanedSourceTypes,
      String subtypePackage) {
    Set<String> visited = new HashSet<>();
    for (JavaType supertype : supertypes) {
      if (requiresCallback(supertype, Map.of(), cleanedSourceTypes, subtypePackage, visited)) {
        return true;
      }
    }
    return false;
  }

  /**
   * Returns {@code true} if a supertype still declares the callback after cleanup, so an
   * {@code @Override} on a preserved callback remains valid. Besides required contracts, this
   * covers concrete superclass callbacks that cleanup keeps because the superclass is not cleaned,
   * its callback is still invoked, or the superclass's own surviving supertypes require it.
   */
  static boolean isDeclaredBySurvivingSupertype(
      Iterable<? extends JavaType> supertypes,
      Set<String> cleanedSourceTypes,
      Set<String> invokedCallbackOwners,
      String subtypePackage) {
    if (isRequiredBySurvivingSupertype(supertypes, cleanedSourceTypes, subtypePackage)) {
      return true;
    }
    Set<String> visited = new HashSet<>();
    for (JavaType supertype : supertypes) {
      Map<String, JavaType> bindings = Map.of();
      JavaType current = supertype;
      while (current instanceof JavaType.FullyQualified fq
          && fq.getKind() == JavaType.FullyQualified.Kind.Class
          && visited.add(fq.getFullyQualifiedName())) {
        bindings = bindingsOf(fq, bindings);
        for (JavaType.Method declared : fq.getMethods()) {
          if (hasCallbackSignature(declared, bindings)
              && isInheritedBy(declared, fq, subtypePackage)
              && (!cleanedSourceTypes.contains(fq.getFullyQualifiedName())
                  || invokedCallbackOwners.contains(fq.getFullyQualifiedName())
                  || isRequiredBySurvivingSupertype(
                      survivingSupertypesOf(fq), cleanedSourceTypes, fq.getPackageName()))) {
            return true;
          }
        }
        current = fq.getSupertype();
      }
    }
    return false;
  }

  /**
   * Returns {@code true} if surviving code invokes or references the callback through the type
   * itself or any of its supertypes. A call typed as a supertype dispatches to the type's override,
   * so the override must survive as well. {@code ExternalTaskHandler} is ignored because cleanup
   * removes that edge, so calls typed as the handler interface no longer reach the class. A call to
   * a supertype callback the type does not inherit never dispatches to the type, so it is ignored.
   */
  static boolean isInvokedThroughTypeOrSupertype(
      JavaType type, Set<String> invokedCallbackOwners) {
    if (!(type instanceof JavaType.FullyQualified fq)) {
      return false;
    }
    if (invokedCallbackOwners.contains(fq.getFullyQualifiedName())) {
      return true;
    }
    Set<String> visited = new HashSet<>();
    visited.add(fq.getFullyQualifiedName());
    for (JavaType supertype : survivingSupertypesOf(fq)) {
      if (isInvokedThroughSupertype(
          supertype, Map.of(), invokedCallbackOwners, fq.getPackageName(), visited)) {
        return true;
      }
    }
    return false;
  }

  private static boolean isInvokedThroughSupertype(
      JavaType type,
      Map<String, JavaType> outerBindings,
      Set<String> invokedCallbackOwners,
      String subtypePackage,
      Set<String> visited) {
    if (!(type instanceof JavaType.FullyQualified fq)
        || TypeUtils.isOfClassType(fq, EXTERNAL_TASK_HANDLER)
        || !visited.add(fq.getFullyQualifiedName())) {
      return false;
    }
    Map<String, JavaType> bindings = bindingsOf(fq, outerBindings);
    if (invokedCallbackOwners.contains(fq.getFullyQualifiedName())) {
      for (JavaType.Method declared : fq.getMethods()) {
        if (hasCallbackSignature(declared, bindings)
            && isInheritedBy(declared, fq, subtypePackage)) {
          return true;
        }
      }
    }
    for (JavaType supertype : survivingSupertypesOf(fq)) {
      if (isInvokedThroughSupertype(
          supertype, bindings, invokedCallbackOwners, subtypePackage, visited)) {
        return true;
      }
    }
    return false;
  }

  private static List<JavaType> survivingSupertypesOf(JavaType.FullyQualified type) {
    List<JavaType> supertypes = new ArrayList<>(type.getInterfaces());
    if (type.getSupertype() != null) {
      supertypes.add(type.getSupertype());
    }
    return supertypes;
  }

  private static boolean requiresCallback(
      JavaType type,
      Map<String, JavaType> outerBindings,
      Set<String> cleanedSourceTypes,
      String subtypePackage,
      Set<String> visited) {
    if (!(type instanceof JavaType.FullyQualified fq)
        || TypeUtils.isOfClassType(fq, EXTERNAL_TASK_HANDLER)
        || !visited.add(fq.getFullyQualifiedName())) {
      return false;
    }
    Map<String, JavaType> bindings = bindingsOf(fq, outerBindings);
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
      if (hasCallbackSignature(declared, bindings)
          && isInheritedBy(declared, fq, subtypePackage)
          && (isInterface || declared.hasFlags(Flag.Abstract))) {
        return true;
      }
    }
    if (!isInterface
        && requiresCallback(
            fq.getSupertype(), bindings, cleanedSourceTypes, subtypePackage, visited)) {
      return true;
    }
    for (JavaType.FullyQualified iface : fq.getInterfaces()) {
      if (requiresCallback(iface, bindings, cleanedSourceTypes, subtypePackage, visited)) {
        return true;
      }
    }
    return false;
  }
}
