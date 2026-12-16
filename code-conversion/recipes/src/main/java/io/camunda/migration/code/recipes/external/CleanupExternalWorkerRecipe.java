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
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.openrewrite.*;
import org.openrewrite.java.*;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.tree.*;
import org.openrewrite.jgit.annotations.NonNull;
import org.openrewrite.marker.SearchResult;

public class CleanupExternalWorkerRecipe
    extends ScanningRecipe<CleanupExternalWorkerRecipe.Accumulator> {

  /** Facts collected across all sources before any worker is cleaned. */
  public static final class Accumulator {
    final Set<String> cleanedSourceTypes = ConcurrentHashMap.newKeySet();
    final Set<String> invokedCallbackOwners = ConcurrentHashMap.newKeySet();
  }

  /** Instantiates a new instance. */
  public CleanupExternalWorkerRecipe() {}

  @Override
  public Accumulator getInitialValue(ExecutionContext ctx) {
    return new Accumulator();
  }

  @Override
  public TreeVisitor<?, ExecutionContext> getScanner(Accumulator acc) {
    return new TreeVisitor<>() {
      private final UsesType<ExecutionContext> usesExternalTask =
          new UsesType<>(ExternalTaskCallbacks.EXTERNAL_TASK, true);

      @Override
      public Tree visit(Tree tree, ExecutionContext ctx) {
        if (!(tree instanceof J.CompilationUnit compilationUnit)) {
          return tree;
        }
        // Any source, even one without an ExternalTask import, may call a worker's callback.
        new CallbackReferenceCollector(acc.invokedCallbackOwners).visit(compilationUnit, ctx);

        J.CompilationUnit matched =
            (J.CompilationUnit) usesExternalTask.visit(compilationUnit, ctx);
        if (matched.getMarkers().findFirst(SearchResult.class).isEmpty()) {
          return tree;
        }

        return new JavaIsoVisitor<ExecutionContext>() {
          @Override
          public J.ClassDeclaration visitClassDeclaration(
              J.ClassDeclaration classDecl, ExecutionContext ctx) {
            if (classDecl.getKind() == J.ClassDeclaration.Kind.Type.Class
                && RecipeUtils.isAssignableTo(
                    classDecl.getType(), ExternalTaskCallbacks.EXTERNAL_TASK_HANDLER)) {
              acc.cleanedSourceTypes.add(classDecl.getType().getFullyQualifiedName());
            }
            // The cleanup visitor does not descend into nested classes, so neither may the scanner.
            return classDecl;
          }
        }.visit(compilationUnit, ctx);
      }
    };
  }

  /**
   * Records the declaring type of every callback that code other than the callback itself calls or
   * references, so cleanup never deletes a method that surviving code still needs.
   */
  private static final class CallbackReferenceCollector extends JavaIsoVisitor<ExecutionContext> {
    private final Set<String> invokedCallbackOwners;

    CallbackReferenceCollector(Set<String> invokedCallbackOwners) {
      this.invokedCallbackOwners = invokedCallbackOwners;
    }

    @Override
    public J.MethodInvocation visitMethodInvocation(
        J.MethodInvocation method, ExecutionContext ctx) {
      record(method.getMethodType());
      return super.visitMethodInvocation(method, ctx);
    }

    @Override
    public J.MemberReference visitMemberReference(
        J.MemberReference memberRef, ExecutionContext ctx) {
      record(memberRef.getMethodType());
      return super.visitMemberReference(memberRef, ctx);
    }

    private void record(JavaType.Method methodType) {
      if (!ExternalTaskCallbacks.isCallbackSignature(methodType)) {
        return;
      }
      String owner = methodType.getDeclaringType().getFullyQualifiedName();
      if (isSelfRecursionInOwnCallback(owner)) {
        return;
      }
      invokedCallbackOwners.add(owner);
    }

    // A reference inside the owner's own callback is removed together with that callback.
    private boolean isSelfRecursionInOwnCallback(String owner) {
      J.MethodDeclaration member = null;
      for (Iterator<Object> path = getCursor().getPath(); path.hasNext(); ) {
        Object value = path.next();
        if (value instanceof J.MethodDeclaration method) {
          member = method;
        } else if (value instanceof J.ClassDeclaration classDecl) {
          if (member != null
              && ExternalTaskCallbacks.isCallback(member)
              && classDecl.getType() != null
              && owner.equals(classDecl.getType().getFullyQualifiedName())) {
            return true;
          }
          member = null;
        }
      }
      return false;
    }
  }

  @Override
  public String getDisplayName() {
    return "Removes external worker-related code";
  }

  @Override
  public String getDescription() {
    return "Removes external worker-related code.";
  }

  @Override
  public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {

    // define preconditions
    TreeVisitor<?, ExecutionContext> check =
        new UsesType<>("org.camunda.bpm.client.task.ExternalTask", true);

    return Preconditions.check(
        check,
        new JavaIsoVisitor<>() {

          final AnnotationMatcher subscription =
              new AnnotationMatcher(
                  "@org.camunda.bpm.client.spring.annotation.ExternalTaskSubscription");

          final AnnotationMatcher override = new AnnotationMatcher("@java.lang.Override");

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
            String workerPackage = classDecl.getType().getPackageName();
            boolean callbackStillRequired =
                ExternalTaskCallbacks.isRequiredBySurvivingSupertype(
                    survivingSupertypes, acc.cleanedSourceTypes, workerPackage);
            boolean callbackStillInvoked =
                ExternalTaskCallbacks.isInvokedThroughTypeOrSupertype(
                    classDecl.getType(), acc.invokedCallbackOwners);
            boolean overrideStillValid =
                callbackStillRequired
                    || ExternalTaskCallbacks.isDeclaredBySurvivingSupertype(
                        survivingSupertypes,
                        acc.cleanedSourceTypes,
                        acc.invokedCallbackOwners,
                        workerPackage);

            List<Statement> filteredStatements = new ArrayList<>();
            for (Statement statement : classDecl.getBody().getStatements()) {
              if (statement instanceof J.MethodDeclaration methDecl
                  && ExternalTaskCallbacks.isCallback(methDecl)) {
                if (callbackStillRequired) {
                  filteredStatements.add(statement);
                } else if (callbackStillInvoked) {
                  filteredStatements.add(
                      overrideStillValid ? methDecl : removeOverride(methDecl));
                }
                continue;
              }
              filteredStatements.add(statement);
            }
            // Tree elements compare equal by id, so compare by identity to detect @Override removal.
            List<Statement> originalStatements = classDecl.getBody().getStatements();
            boolean statementsChanged = filteredStatements.size() != originalStatements.size();
            for (int i = 0; !statementsChanged && i < originalStatements.size(); i++) {
              statementsChanged = filteredStatements.get(i) != originalStatements.get(i);
            }

            List<J.Annotation> filteredAnnotations =
                classDecl.getLeadingAnnotations().stream()
                    .filter((annotation -> !(subscription.matches(annotation))))
                    .toList();

            int implementsCount =
                classDecl.getImplements() == null ? 0 : classDecl.getImplements().size();
            if (updatedImplements.size() == implementsCount
                && !statementsChanged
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

          private J.MethodDeclaration removeOverride(J.MethodDeclaration method) {
            List<J.Annotation> annotations =
                method.getLeadingAnnotations().stream()
                    .filter(annotation -> !override.matches(annotation))
                    .toList();
            if (annotations.size() == method.getLeadingAnnotations().size()) {
              return method;
            }
            // Keep the method's own indentation instead of the removed annotation's.
            Space prefix = method.getLeadingAnnotations().get(0).getPrefix();
            J.MethodDeclaration updated =
                method.withLeadingAnnotations(
                    ListUtils.mapFirst(annotations, a -> a.withPrefix(prefix)));
            if (annotations.isEmpty()) {
              updated =
                  updated.getModifiers().isEmpty()
                      ? updated.withReturnTypeExpression(
                          updated.getReturnTypeExpression().withPrefix(prefix))
                      : updated.withModifiers(
                          ListUtils.mapFirst(updated.getModifiers(), m -> m.withPrefix(prefix)));
            }
            return updated;
          }
        });
  }
}
