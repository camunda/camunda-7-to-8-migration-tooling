/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.code.recipes.delegate;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import io.camunda.migration.code.recipes.utils.RecipeUtils;
import org.openrewrite.*;
import org.openrewrite.java.*;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.*;
import org.openrewrite.jgit.annotations.NonNull;

public class CleanupDelegateRecipe extends ScanningRecipe<CleanupDelegateRecipe.ContractState> {

  /** Instantiates a new instance. */
  public CleanupDelegateRecipe() {}

  @Override
  public String getDisplayName() {
    return "Removes delegate-related code";
  }

  @Override
  public String getDescription() {
    return "Removes delegate-related code.";
  }

  @Override
  public ContractState getInitialValue(ExecutionContext ctx) {
    return new ContractState();
  }

  @Override
  public TreeVisitor<?, ExecutionContext> getScanner(ContractState state) {
    return new JavaIsoVisitor<ExecutionContext>() {

      @Override
      @NonNull
      public J.ClassDeclaration visitClassDeclaration(
          @NonNull J.ClassDeclaration classDecl, ExecutionContext ctx) {
        JavaType.FullyQualified type = TypeUtils.asFullyQualified(classDecl.getType());
        if (type != null) {
          String typeName = type.getFullyQualifiedName();
          state.sourceTypeNames.add(typeName);
          if (classDecl.getKind() == J.ClassDeclaration.Kind.Type.Class
              && isJavaDelegateAssignable(type)) {
            if (type.getSupertype() != null) {
              state.contractSuperTypeNames.put(
                  typeName, type.getSupertype().getFullyQualifiedName());
            }
            if (RecipeUtils.hasMethodInvocationOrReferenceWithArgumentType(
                    classDecl,
                    "execute",
                    "org.camunda.bpm.engine.delegate.DelegateExecution")
                || RecipeUtils.hasContractDependentThis(
                    classDecl,
                    "org.camunda.bpm.engine.delegate.JavaDelegate",
                    "execute",
                    "org.camunda.bpm.engine.delegate.DelegateExecution")) {
              state.retainedTypeNames.add(typeName);
            }
          }
        }
        return super.visitClassDeclaration(classDecl, ctx);
      }
    };
  }

  @Override
  public TreeVisitor<?, ExecutionContext> getVisitor(ContractState state) {
    RecipeUtils.retainContractAncestors(state.retainedTypeNames, state.contractSuperTypeNames);

    // define preconditions
    TreeVisitor<?, ExecutionContext> check =
        new UsesType<>("org.camunda.bpm.engine.delegate.JavaDelegate", true);

    return Preconditions.check(
        check,
        new JavaIsoVisitor<>() {

          @Override
          @NonNull
          public J.ClassDeclaration visitClassDeclaration(
              @NonNull J.ClassDeclaration classDecl, ExecutionContext ctx) {

            // Skip interfaces, but keep traversing so nested types are still visited.
            if (classDecl.getKind() != J.ClassDeclaration.Kind.Type.Class) {
              return super.visitClassDeclaration(classDecl, ctx);
            }

            // Preserve delegate code when migration already warned that the body could not be
            // copied automatically, so users can still migrate it manually.
            if (hasDelegateBodyWarning(classDecl)) {
              return super.visitClassDeclaration(classDecl, ctx);
            }

            if (!isJavaDelegateAssignable(classDecl.getType())) {
              return super.visitClassDeclaration(classDecl, ctx);
            }

            JavaType.FullyQualified type = TypeUtils.asFullyQualified(classDecl.getType());
            if (type != null && state.retainedTypeNames.contains(type.getFullyQualifiedName())) {
              return super.visitClassDeclaration(classDecl, ctx);
            }

            boolean preserveInheritedDelegateMethod =
                RecipeUtils.hasRetainedContractAncestor(
                    classDecl.getType(),
                    state.sourceTypeNames,
                    state.retainedTypeNames,
                    "org.camunda.bpm.engine.delegate.JavaDelegate");

            List<TypeTree> updatedImplements =
                classDecl.getImplements() == null
                    ? Collections.emptyList()
                    : classDecl.getImplements().stream()
                        .filter(id -> !isJavaDelegateAssignable(id.getType()))
                        .collect(Collectors.toList());

            List<Statement> filteredStatements =
                classDecl.getBody().getStatements().stream()
                    .filter(
                        (statement ->
                            !(statement instanceof J.MethodDeclaration methDecl
                                && isDelegateExecute(methDecl)
                                && !preserveInheritedDelegateMethod)))
                    .toList();

            maybeRemoveImport("org.camunda.bpm.engine.delegate.JavaDelegate");
            maybeRemoveImport("org.camunda.bpm.engine.delegate.DelegateExecution");

            return super.visitClassDeclaration(
                classDecl
                    .withBody(classDecl.getBody().withStatements(filteredStatements))
                    .withImplements(updatedImplements.isEmpty() ? null : updatedImplements),
                ctx);
          }

          private boolean isDelegateExecute(J.MethodDeclaration method) {
            return method.getSimpleName().equals("execute")
                && method.getParameters().size() == 1
                && method.getParameters().get(0) instanceof J.VariableDeclarations parameter
                && TypeUtils.isOfClassType(
                    parameter.getType(), "org.camunda.bpm.engine.delegate.DelegateExecution");
          }
        });
  }

  private static boolean hasDelegateBodyWarning(J.ClassDeclaration classDecl) {
    List<Comment> comments =
        classDecl.getComments() == null ? Collections.emptyList() : classDecl.getComments();
    return comments.stream()
        .filter(c -> c instanceof TextComment)
        .map(c -> (TextComment) c)
        .anyMatch(
            c -> c.getText().contains(MigrateExecutionRecipe.DELEGATE_BODY_COPY_WARNING_SENTINEL));
  }

  private static boolean isJavaDelegateAssignable(JavaType type) {
    return RecipeUtils.isAssignableTo(type, "org.camunda.bpm.engine.delegate.JavaDelegate");
  }

  static class ContractState {
    private final Set<String> sourceTypeNames = new HashSet<>();
    private final Set<String> retainedTypeNames = new HashSet<>();
    private final Map<String, String> contractSuperTypeNames = new HashMap<>();
  }
}
