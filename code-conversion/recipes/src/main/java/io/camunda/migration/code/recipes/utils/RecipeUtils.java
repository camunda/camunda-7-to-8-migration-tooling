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

  /** Checks whether code uses this instance as a value of its legacy delegate/listener contract. */
  public static boolean hasContractDependentThis(
      J.ClassDeclaration classDeclaration,
      String contractType,
      String methodName,
      String argumentType) {
    JavaType.FullyQualified classType = TypeUtils.asFullyQualified(classDeclaration.getType());
    if (classType == null || !isAssignableTo(classType, contractType)) {
      return false;
    }

    String className = classType.getFullyQualifiedName();
    AtomicBoolean found = new AtomicBoolean();
    new JavaIsoVisitor<AtomicBoolean>() {

      @Override
      public J.VariableDeclarations visitVariableDeclarations(
          J.VariableDeclarations declarations, AtomicBoolean found) {
        if (isContractType(declarations.getType())) {
          for (J.VariableDeclarations.NamedVariable variable : declarations.getVariables()) {
            if (isThisReference(variable.getInitializer(), className)) {
              found.set(true);
            }
          }
        }
        return super.visitVariableDeclarations(declarations, found);
      }

      @Override
      public J.Return visitReturn(J.Return returnTree, AtomicBoolean found) {
        J.MethodDeclaration method = getCursor().firstEnclosing(J.MethodDeclaration.class);
        if (method != null
            && method.getMethodType() != null
            && isContractType(method.getMethodType().getReturnType())
            && isThisReference(returnTree.getExpression(), className)) {
          found.set(true);
        }
        return super.visitReturn(returnTree, found);
      }

      @Override
      public J.Assignment visitAssignment(J.Assignment assignment, AtomicBoolean found) {
        if (isContractType(assignment.getVariable().getType())
            && isThisReference(assignment.getAssignment(), className)) {
          found.set(true);
        }
        return super.visitAssignment(assignment, found);
      }

      @Override
      public J.MethodInvocation visitMethodInvocation(
          J.MethodInvocation invocation, AtomicBoolean found) {
        JavaType.Method methodType = invocation.getMethodType();
        if (methodType != null
            && hasContractTypedThisArgument(
                invocation.getArguments(),
                methodType.getParameterTypes(),
                className,
                contractType)) {
          found.set(true);
        }
        if (methodName.equals(invocation.getSimpleName())
            && hasMethodInvocationArgumentType(invocation, argumentType)
            && isThisMethodReceiver(invocation.getSelect(), className)) {
          found.set(true);
        }
        return super.visitMethodInvocation(invocation, found);
      }

      @Override
      public J.MemberReference visitMemberReference(
          J.MemberReference reference, AtomicBoolean found) {
        JavaType.Method methodType = reference.getMethodType();
        if (methodName.equals(reference.getReference().getSimpleName())
            && methodType != null
            && methodType.getParameterTypes().size() == 1
            && isAssignableTo(methodType.getParameterTypes().get(0), argumentType)
            && isThisReference(reference.getContaining(), className)) {
          found.set(true);
        }
        return super.visitMemberReference(reference, found);
      }

      @Override
      public J.NewClass visitNewClass(J.NewClass newClass, AtomicBoolean found) {
        JavaType.Method constructorType = newClass.getConstructorType();
        if (constructorType != null
            && hasContractTypedThisArgument(
                newClass.getArguments(),
                constructorType.getParameterTypes(),
                className,
                contractType)) {
          found.set(true);
        }
        return super.visitNewClass(newClass, found);
      }

      private boolean isContractType(JavaType type) {
        return RecipeUtils.isAssignableTo(type, contractType);
      }
    }.visit(classDeclaration, found);
    return found.get();
  }

  private static boolean hasContractTypedThisArgument(
      List<Expression> arguments,
      List<JavaType> parameterTypes,
      String className,
      String contractType) {
    for (int i = 0; i < arguments.size() && i < parameterTypes.size(); i++) {
      if (isThisReference(arguments.get(i), className)
          && isAssignableTo(parameterTypes.get(i), contractType)) {
        return true;
      }
    }
    return false;
  }

  private static boolean hasMethodInvocationArgumentType(
      J.MethodInvocation invocation, String argumentType) {
    if (invocation.getArguments().size() != 1) {
      return false;
    }

    JavaType.Method methodType = invocation.getMethodType();
    return isAssignableTo(invocation.getArguments().get(0).getType(), argumentType)
        || (methodType != null
            && methodType.getParameterTypes().size() == 1
            && isAssignableTo(methodType.getParameterTypes().get(0), argumentType));
  }

  private static boolean isThisMethodReceiver(Expression expression, String className) {
    return isThisReference(expression, className)
        || (expression instanceof J.FieldAccess fieldAccess
            && isThisReference(fieldAccess.getTarget(), className));
  }

  private static boolean isThisReference(Expression expression, String className) {
    if (expression instanceof J.Identifier identifier) {
      return "this".equals(identifier.getSimpleName())
          && TypeUtils.isOfClassType(identifier.getType(), className);
    }
    if (expression instanceof J.FieldAccess fieldAccess) {
      return "this".equals(fieldAccess.getName().getSimpleName())
          && TypeUtils.isOfClassType(fieldAccess.getType(), className);
    }
    return false;
  }

  /** Retains source ancestors of contract-dependent types. */
  public static void retainContractAncestors(
      Set<String> retainedTypeNames, Map<String, String> contractSuperTypeNames) {
    List<String> pending = new ArrayList<>(retainedTypeNames);
    for (int i = 0; i < pending.size(); i++) {
      String superTypeName = contractSuperTypeNames.get(pending.get(i));
      if (superTypeName != null
          && contractSuperTypeNames.containsKey(superTypeName)
          && retainedTypeNames.add(superTypeName)) {
        pending.add(superTypeName);
      }
    }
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
