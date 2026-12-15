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
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;
import org.openrewrite.*;
import org.openrewrite.java.*;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.*;
import org.openrewrite.jgit.annotations.NonNull;

public class CleanupExternalWorkerRecipe extends Recipe {

  /** Instantiates a new instance. */
  public CleanupExternalWorkerRecipe() {}

  @Override
  public String getDisplayName() {
    return "Removes external worker-related code";
  }

  @Override
  public String getDescription() {
    return "Removes external worker-related code.";
  }

  @Override
  public TreeVisitor<?, ExecutionContext> getVisitor() {

    // define preconditions
    TreeVisitor<?, ExecutionContext> check =
        new UsesType<>("org.camunda.bpm.client.task.ExternalTask", true);

    return Preconditions.check(
        check,
        new JavaIsoVisitor<>() {

          final AnnotationMatcher subscription =
              new AnnotationMatcher(
                  "@org.camunda.bpm.client.spring.annotation.ExternalTaskSubscription");

          @Override
          @NonNull
          public J.ClassDeclaration visitClassDeclaration(
              @NonNull J.ClassDeclaration classDecl, ExecutionContext ctx) {

            // Skip interfaces
            if (classDecl.getKind() != J.ClassDeclaration.Kind.Type.Class) {
              return classDecl;
            }

            if (!RecipeUtils.isAssignableTo(
                classDecl.getType(), ExternalTaskCallbacks.EXTERNAL_TASK_HANDLER)) {
              return classDecl;
            }

            // Filter out the interface to remove
            List<TypeTree> updatedImplements = classDecl.getImplements() == null ? Collections.emptyList() :
                classDecl.getImplements().stream()
                    .filter(
                        id ->
                            !TypeUtils.isOfClassType(
                                id.getType(), ExternalTaskCallbacks.EXTERNAL_TASK_HANDLER))
                    .collect(Collectors.toList());

            List<JavaType> survivingSupertypes = new ArrayList<>();
            updatedImplements.forEach(id -> survivingSupertypes.add(id.getType()));
            if (classDecl.getExtends() != null) {
              survivingSupertypes.add(classDecl.getExtends().getType());
            }
            boolean callbackStillRequired =
                ExternalTaskCallbacks.isRequiredBySurvivingSupertype(survivingSupertypes);

            List<Statement> filteredStatements =
                callbackStillRequired
                    ? classDecl.getBody().getStatements()
                    : classDecl.getBody().getStatements().stream()
                        .filter(
                            statement ->
                                !(statement instanceof J.MethodDeclaration methDecl
                                    && ExternalTaskCallbacks.isCallback(methDecl)))
                        .toList();

            List<J.Annotation> filteredAnnotations =
                classDecl.getLeadingAnnotations().stream()
                    .filter((annotation -> !(subscription.matches(annotation))))
                    .toList();

            int implementsCount =
                classDecl.getImplements() == null ? 0 : classDecl.getImplements().size();
            if (updatedImplements.size() == implementsCount
                && filteredStatements.size() == classDecl.getBody().getStatements().size()
                && filteredAnnotations.size() == classDecl.getLeadingAnnotations().size()) {
              return classDecl;
            }

            maybeRemoveImport("org.camunda.bpm.client.task.ExternalTask");
            maybeRemoveImport("org.camunda.bpm.client.task.ExternalTaskService");
            maybeRemoveImport("org.camunda.bpm.client.task.ExternalTaskHandler");
            maybeRemoveImport("org.camunda.bpm.client.spring.annotation.ExternalTaskSubscription");

            return classDecl
                .withBody(classDecl.getBody().withStatements(filteredStatements))
                .withImplements(updatedImplements.isEmpty() ? null : updatedImplements)
                .withLeadingAnnotations(filteredAnnotations);
          }
        });
  }
}
