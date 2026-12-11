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

public class CleanupExecutionListenerRecipe
    extends ScanningRecipe<CleanupExecutionListenerRecipe.ContractState> {

  /** Instantiates a new instance. */
  public CleanupExecutionListenerRecipe() {}

  @Override
  public String getDisplayName() {
    return "Removes ExecutionListener-related code";
  }

  @Override
  public String getDescription() {
    return "Removes ExecutionListener-related code.";
  }

  @Override
  public ContractState getInitialValue(ExecutionContext ctx) {
    return new ContractState();
  }

  @Override
  public TreeVisitor<?, ExecutionContext> getScanner(ContractState state) {
    return new JavaIsoVisitor<ExecutionContext>() {

      @Override
      public J.ClassDeclaration visitClassDeclaration(
          J.ClassDeclaration classDecl, ExecutionContext ctx) {
        JavaType.FullyQualified type = TypeUtils.asFullyQualified(classDecl.getType());
        if (type != null) {
          String typeName = type.getFullyQualifiedName();
          state.sourceTypeNames.add(typeName);
          if (classDecl.getKind() == J.ClassDeclaration.Kind.Type.Class
              && RecipeUtils.isAssignableTo(
                  type, "org.camunda.bpm.engine.delegate.ExecutionListener")) {
            if (type.getSupertype() != null) {
              state.contractSuperTypeNames.put(
                  typeName, type.getSupertype().getFullyQualifiedName());
            }
            if (RecipeUtils.hasMethodInvocationOrReferenceWithArgumentType(
                    classDecl,
                    "notify",
                    "org.camunda.bpm.engine.delegate.DelegateExecution")
                || RecipeUtils.hasContractDependentThis(
                    classDecl,
                    "org.camunda.bpm.engine.delegate.ExecutionListener",
                    "notify",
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
        new UsesType<>("org.camunda.bpm.engine.delegate.ExecutionListener", true);

    return Preconditions.check(
        check,
        new JavaIsoVisitor<>() {

          @Override
          @NonNull
          public J.ClassDeclaration visitClassDeclaration(
              @NonNull J.ClassDeclaration classDecl, ExecutionContext ctx) {

            // Skip interfaces
            if (classDecl.getKind() != J.ClassDeclaration.Kind.Type.Class) {
              return classDecl;
            }

            JavaType.FullyQualified type = TypeUtils.asFullyQualified(classDecl.getType());
            if (type != null && state.retainedTypeNames.contains(type.getFullyQualifiedName())) {
              return super.visitClassDeclaration(classDecl, ctx);
            }

            boolean preserveInheritedNotifyMethod =
                RecipeUtils.hasRetainedContractAncestor(
                    classDecl.getType(),
                    state.sourceTypeNames,
                    state.retainedTypeNames,
                    "org.camunda.bpm.engine.delegate.ExecutionListener");

            // Filter out the ExecutionListener interface
            List<TypeTree> updatedImplements = classDecl.getImplements() == null ? Collections.emptyList() :
                classDecl.getImplements().stream()
                    .filter(
                        id ->
                            !TypeUtils.isOfClassType(
                                id.getType(), "org.camunda.bpm.engine.delegate.ExecutionListener"))
                    .collect(Collectors.toList());

            // Filter out the notify method
            List<Statement> filteredStatements =
                classDecl.getBody().getStatements().stream()
                    .filter(
                        (statement ->
                            !(statement instanceof J.MethodDeclaration methDecl
                                && methDecl.getSimpleName().equals("notify")
                                && RecipeUtils.hasParametersOfTypes(
                                    methDecl,
                                    "org.camunda.bpm.engine.delegate.DelegateExecution")
                                && !preserveInheritedNotifyMethod)))
                    .toList();

            maybeRemoveImport("org.camunda.bpm.engine.delegate.ExecutionListener");
            maybeRemoveImport("org.camunda.bpm.engine.delegate.DelegateExecution");

            return classDecl
                .withBody(classDecl.getBody().withStatements(filteredStatements))
                .withImplements(updatedImplements.isEmpty() ? null : updatedImplements);
          }
        });
  }

  static class ContractState {
    private final Set<String> sourceTypeNames = new HashSet<>();
    private final Set<String> retainedTypeNames = new HashSet<>();
    private final Map<String, String> contractSuperTypeNames = new HashMap<>();
  }
}
