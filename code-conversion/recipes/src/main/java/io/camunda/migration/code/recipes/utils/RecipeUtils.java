/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.code.recipes.utils;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.openrewrite.Cursor;
import org.openrewrite.Tree;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.tree.*;
import org.openrewrite.marker.Markers;

public class RecipeUtils {

  /**
   * Builds the TODO comment used when a Camunda 7 {@code businessKey} /
   * {@code processInstanceBusinessKey} is dropped and should be replaced by the Camunda 8 process
   * instance {@code businessId}.
   *
   * <p>Only use this on process-instance <em>creation</em> and <em>search</em> paths. Business ID is
   * not a replacement for message correlation (which uses a correlation key), so correlate-message
   * paths must keep a neutral "was removed" comment instead.
   */
  public static String businessIdHint(String removedMethod) {
    return " TODO: " + removedMethod + " was removed - use businessId (Camunda 8.9+) instead";
  }

  /**
   * Extra hint used alongside {@link #businessIdHint} on process-instance <em>creation</em> paths
   * where a {@code businessKey} is dropped without an automatic {@code businessId} replacement.
   *
   * <p>If the former {@code businessKey} was also propagated to a called process via a
   * {@code <camunda:in businessKey="..." />} mapping on a BPMN call activity, that propagation must
   * be migrated to Business ID on the diagram side as well. This is out of scope for code recipes
   * (handled by the diagram converter), so we only surface it as a reminder here.
   */
  public static String businessIdCallActivityHint() {
    return " TODO: if this businessKey was propagated to a called process via <camunda:in"
        + " businessKey=\"...\" /> on a BPMN call activity, migrate that propagation to businessId in"
        + " the diagram as well (diagram converter). Camunda 8.10+ can override the inherited"
        + " businessId with a literal or FEEL expression when the child needs a different ID.";
  }

  public static boolean hasParametersOfTypes(
      J.MethodDeclaration method, String... parameterTypes) {
    List<Statement> parameters = method.getParameters();
    if (parameters.size() != parameterTypes.length) {
      return false;
    }

    for (int i = 0; i < parameters.size(); i++) {
      if (!(parameters.get(i) instanceof J.VariableDeclarations parameter)
          || !TypeUtils.isOfClassType(parameter.getType(), parameterTypes[i])) {
        return false;
      }
    }
    return true;
  }

  public static boolean hasMethodInvocationWithArgumentType(
      J.ClassDeclaration classDeclaration, String methodName, String argumentType) {
    return hasMethodUsageWithArgumentType(classDeclaration, methodName, argumentType, false);
  }

  /** Checks for invocations or method references with a single parameter of the supplied type. */
  public static boolean hasMethodInvocationOrReferenceWithArgumentType(
      J.ClassDeclaration classDeclaration, String methodName, String argumentType) {
    return hasMethodUsageWithArgumentType(classDeclaration, methodName, argumentType, true);
  }

  private static boolean hasMethodUsageWithArgumentType(
      J.ClassDeclaration classDeclaration,
      String methodName,
      String argumentType,
      boolean includeMethodReferences) {
    AtomicBoolean found = new AtomicBoolean();
    new JavaIsoVisitor<AtomicBoolean>() {

      @Override
      public J.ClassDeclaration visitClassDeclaration(
          J.ClassDeclaration declaration, AtomicBoolean found) {
        if (declaration != classDeclaration) {
          return declaration;
        }
        return super.visitClassDeclaration(declaration, found);
      }

      @Override
      public J.MethodInvocation visitMethodInvocation(
          J.MethodInvocation invocation, AtomicBoolean found) {
        if (methodName.equals(invocation.getSimpleName())
            && invocation.getArguments().size() == 1
            && (isAssignableTo(invocation.getArguments().get(0).getType(), argumentType)
                || (invocation.getMethodType() != null
                    && invocation.getMethodType().getParameterTypes().size() == 1
                    && isAssignableTo(
                        invocation.getMethodType().getParameterTypes().get(0), argumentType)))) {
          found.set(true);
          return invocation;
        }
        return super.visitMethodInvocation(invocation, found);
      }

      @Override
      public J.MemberReference visitMemberReference(
          J.MemberReference reference, AtomicBoolean found) {
        if (!includeMethodReferences) {
          return super.visitMemberReference(reference, found);
        }
        JavaType.Method methodType = reference.getMethodType();
        if (methodName.equals(reference.getReference().getSimpleName())
            && methodType != null
            && methodType.getParameterTypes().size() == 1
            && isAssignableTo(methodType.getParameterTypes().get(0), argumentType)) {
          found.set(true);
          return reference;
        }
        return super.visitMemberReference(reference, found);
      }
    }.visit(classDeclaration, found);
    return found.get();
  }

  /**
   * Checks whether a superclass retains the legacy contract or is outside the rewrite source set.
   */
  public static boolean hasRetainedContractAncestor(
      JavaType type,
      Set<String> sourceTypeNames,
      Set<String> retainedTypeNames,
      String contractType) {
    JavaType.FullyQualified fullyQualified = TypeUtils.asFullyQualified(type);
    if (fullyQualified == null) {
      return false;
    }

    Set<String> visited = new HashSet<>();
    JavaType.FullyQualified ancestor = fullyQualified.getSupertype();
    while (ancestor != null) {
      String ancestorName = ancestor.getFullyQualifiedName();
      if (!visited.add(ancestorName)) {
        return false;
      }
      if (retainedTypeNames.contains(ancestorName)) {
        return true;
      }
      if (!sourceTypeNames.contains(ancestorName) && isAssignableTo(ancestor, contractType)) {
        return true;
      }
      ancestor = ancestor.getSupertype();
    }
    return false;
  }

  public static J.Identifier createSimpleIdentifier(String simpleName, String javaType) {
    return new J.Identifier(
        Tree.randomId(),
        Space.EMPTY,
        Markers.EMPTY,
        null,
        simpleName,
        JavaType.ShallowClass.build(javaType),
        null);
  }

  public static Comment createSimpleComment(Statement statement, String text) {
    return new TextComment(false, text, "\n" + statement.getPrefix().getIndent(), Markers.EMPTY);
  }

  public static JavaTemplate createSimpleJavaTemplate(String code) {
    return JavaTemplate.builder(code)
        .javaParser(JavaParser.fromJavaVersion().classpath(JavaParser.runtimeClasspath()))
        .build();
  }

  public static JavaTemplate createSimpleJavaTemplate(String code, String... imports) {
    return JavaTemplate.builder(code)
        .javaParser(JavaParser.fromJavaVersion().classpath(JavaParser.runtimeClasspath()))
        .imports(imports)
        .build();
  }

  public static Expression applyTemplate(
      JavaTemplate template,
      Expression expression,
      Cursor cursor,
      Object[] args,
      List<String> textComments) {
    return template
        .apply(cursor, expression.getCoordinates().replace(), args)
        .withComments(
            Stream.concat(
                    expression.getComments().stream(),
                    textComments.stream()
                        .map(
                            text ->
                                (Comment)
                                    new TextComment(
                                        false,
                                        text,
                                        "\n"
                                            + (expression.getPrefix() != null
                                                ? expression.getPrefix().getIndent()
                                                : ""),
                                        Markers.EMPTY)))
                .toList());
  }

  public static Expression updateType(Cursor cursor, Expression input) {

    if (!(input instanceof J.Identifier identifier)) {
      return input;
    }

    String newFqn = cursor.getNearestMessage(identifier.getSimpleName());

    if (newFqn != null) {
      return identifier.withType(JavaType.buildType(newFqn));
    }
    return input;
  }

  public static String getShortName(String fqn) {
    if (fqn == null || fqn.isEmpty()) {
      return fqn;
    }

    int genericStart = fqn.indexOf('<');
    if (genericStart == -1) {
      // No generics, return the simple class name
      return fqn.substring(fqn.lastIndexOf('.') + 1);
    }

    String rawType = fqn.substring(0, genericStart);
    String genericPart = fqn.substring(genericStart + 1, fqn.length() - 1); // remove < and >

    String rawShort = rawType.substring(rawType.lastIndexOf('.') + 1);
    String[] genericTypes = genericPart.split("\\s*,\\s*");
    StringJoiner joiner = new StringJoiner(", ");
    for (String g : genericTypes) {
      joiner.add(g.substring(g.lastIndexOf('.') + 1));
    }

    return rawShort + "<" + joiner + ">";
  }

  public static String getGenericShortName(String fqn) {
    if (fqn == null || fqn.isEmpty()) {
      return fqn;
    }

    int genericStart = fqn.indexOf('<');
    if (genericStart == -1) {
      // No generics, return the simple class name
      return fqn.substring(fqn.lastIndexOf('.') + 1);
    }

    String genericPart = fqn.substring(genericStart + 1, fqn.length() - 1); // remove < and >

    String[] genericTypes = genericPart.split("\\s*,\\s*");
    StringJoiner joiner = new StringJoiner(", ");
    for (String g : genericTypes) {
      joiner.add(g.substring(g.lastIndexOf('.') + 1));
    }

    return joiner + "";
  }

  public static String getGenericLongName(String fqn) {
    if (fqn == null || fqn.isEmpty()) {
      return fqn;
    }

    int genericStart = fqn.indexOf('<');
    if (genericStart == -1) {
      // No generics, return the simple class name
      return fqn;
    }

    String genericPart = fqn.substring(genericStart + 1, fqn.length() - 1); // remove < and >

    String[] genericTypes = genericPart.split("\\s*,\\s*");
    StringJoiner joiner = new StringJoiner(", ");
    for (String g : genericTypes) {
      joiner.add(g);
    }

    return joiner + "";
  }

  /**
   * Checks whether the given type is assignable to the supplied fully-qualified class name, walking
   * supertypes and interfaces recursively.
   */
  public static boolean isAssignableTo(JavaType type, String fullyQualifiedName) {
    return type != null && isAssignableTo(type, fullyQualifiedName, new HashSet<>());
  }

  private static boolean isAssignableTo(
      JavaType type, String fullyQualifiedName, Set<String> visited) {
    if (!visited.add(type.toString())) {
      return false;
    }
    if (TypeUtils.isOfClassType(type, fullyQualifiedName)) {
      return true;
    }
    if (type instanceof JavaType.FullyQualified fullyQualified) {
      JavaType.FullyQualified supertype = fullyQualified.getSupertype();
      if (supertype != null && isAssignableTo(supertype, fullyQualifiedName, visited)) {
        return true;
      }
      for (JavaType.FullyQualified iface : fullyQualified.getInterfaces()) {
        if (isAssignableTo(iface, fullyQualifiedName, visited)) {
          return true;
        }
      }
    }
    return false;
  }
}
