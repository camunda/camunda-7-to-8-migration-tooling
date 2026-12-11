/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.code.recipes.delegate;

import static org.openrewrite.java.Assertions.java;

import org.junit.jupiter.api.Test;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

public class MigrateExecutionRecipeWarningTest implements RewriteTest {

  @Override
  public void defaults(RecipeSpec spec) {
    spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateMigrateRecipes")
        .parser(JavaParser.fromJavaVersion().classpath(JavaParser.runtimeClasspath()));
  }

  @Test
  void warnsWhenJobWorkerStubIsMissing() {
    rewriteRun(
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;
            import org.springframework.stereotype.Component;

            @Component
            public class MissingStubDelegate implements JavaDelegate {

                @Override
                public void execute(DelegateExecution execution) throws Exception {
                    execution.setVariable("done", true);
                }
            }
            """,
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;
            import org.springframework.stereotype.Component;

            /* The delegate execute(DelegateExecution) method exists, but no generated executeJob(ActivatedJob) stub was found. The delegate body could not be copied automatically; migrate it manually.*/
            @Component
            public class MissingStubDelegate implements JavaDelegate {

                @Override
                public void execute(DelegateExecution execution) throws Exception {
                    execution.setVariable("done", true);
                }
            }
            """));
  }

  @Test
  void preservesOriginalDelegateWhenAllRecipesWarn() {
    rewriteRun(
        spec -> spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes"),
        java(
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;
            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;
            import org.springframework.stereotype.Component;

            import java.util.Map;

            @Component
            public class UnmigratableDelegate implements JavaDelegate {

                @JobWorker(type = "unmigratableDelegate")
                public Map<String, Object> executeJob(ActivatedJob job) {
                    return null;
                }

                @Override
                public void execute(DelegateExecution execution) throws Exception {
                    execution.setVariable("done", true);
                }
            }
            """,
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;
            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;
            import org.springframework.stereotype.Component;

            import java.util.Map;

            /* Could not copy delegate body: execute(DelegateExecution) or executeJob(ActivatedJob) is not in the expected shape. The delegate body could not be copied automatically; migrate the logic manually.*/
            @Component
            public class UnmigratableDelegate implements JavaDelegate {

                @JobWorker(type = "unmigratableDelegate")
                public Map<String, Object> executeJob(ActivatedJob job) {
                    return null;
                }

                @Override
                public void execute(DelegateExecution execution) throws Exception {
                    execution.setVariable("done", true);
                }
            }
            """));
  }

  @Test
  void migratesConcreteDelegateExtendingEmptyAbstractBase() {
    rewriteRun(
        spec -> spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes"),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class Base implements JavaDelegate {
            }
            """,
            """
            package org.camunda.community.migration.example;

            abstract class Base {
            }
            """),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;

            class Child extends Base {

                @Override
                public void execute(DelegateExecution execution) throws Exception {
                    execution.setVariable("done", true);
                }
            }
            """,
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;

            import java.util.HashMap;
            import java.util.Map;

            class Child extends Base {

                @JobWorker(type = "child", autoComplete = true)
                public Map<String, Object> executeJobMigrated(ActivatedJob job) throws Exception {
                    Map<String, Object> resultMap = new HashMap<>();
                    resultMap.put("done", true);
                    return resultMap;
                }
            }
            """));
  }

  @Test
  void migratesConcreteDelegateExtendingAbstractBaseWithFields() {
    rewriteRun(
        spec -> spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes"),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class Base implements JavaDelegate {
                private final String name = "base";
            }
            """,
            """
            package org.camunda.community.migration.example;

            abstract class Base {
                private final String name = "base";
            }
            """),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;

            class Child extends Base {

                @Override
                public void execute(DelegateExecution execution) throws Exception {
                    execution.setVariable("done", true);
                }
            }
            """,
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;

            import java.util.HashMap;
            import java.util.Map;

            class Child extends Base {

                @JobWorker(type = "child", autoComplete = true)
                public Map<String, Object> executeJobMigrated(ActivatedJob job) throws Exception {
                    Map<String, Object> resultMap = new HashMap<>();
                    resultMap.put("done", true);
                    return resultMap;
                }
            }
            """));
  }

  @Test
  void removesStaleWarningFromAbstractDelegateBaseWithNoExecutionMethods() {
    rewriteRun(
        spec -> spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes"),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.JavaDelegate;

            /* Neither execute(DelegateExecution) nor executeJob(ActivatedJob) was found. The delegate body could not be copied automatically; migrate it manually.*/
            abstract class Base implements JavaDelegate {
                private final String name = "base";
            }
            """,
            """
            package org.camunda.community.migration.example;

            abstract class Base {
                private final String name = "base";
            }
            """));
  }

  @Test
  void preservesInheritedDelegateContractWhenChildCannotBeMigrated() {
    rewriteRun(
        spec -> spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes"),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class Base implements JavaDelegate {
            }
            """,
            """
            package org.camunda.community.migration.example;

            abstract class Base {
            }
            """),
        java(
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;
            import org.camunda.bpm.engine.delegate.DelegateExecution;

            import java.util.Map;

            class UnmigratableChild extends Base {

                @JobWorker(type = "unmigratableChild")
                public Map<String, Object> executeJob(ActivatedJob job) {
                    return null;
                }

                @Override
                public void execute(DelegateExecution execution) throws Exception {
                    execution.setVariable("done", true);
                }
            }
            """,
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;
            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            import java.util.Map;

            /* Could not copy delegate body: execute(DelegateExecution) or executeJob(ActivatedJob) is not in the expected shape. The delegate body could not be copied automatically; migrate the logic manually.*/
            class UnmigratableChild extends Base implements JavaDelegate {

                @JobWorker(type = "unmigratableChild")
                public Map<String, Object> executeJob(ActivatedJob job) {
                    return null;
                }

                @Override
                public void execute(DelegateExecution execution) throws Exception {
                    execution.setVariable("done", true);
                }
            }
            """));
  }

  @Test
  void retriesBodyCopyAfterPreviouslyWarnedStubBecomesAvailable() {
    rewriteRun(
        spec -> spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes"),
        java(
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;
            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            import java.util.HashMap;
            import java.util.Map;

            /* The delegate execute(DelegateExecution) method exists, but no generated executeJob(ActivatedJob) stub was found. The delegate body could not be copied automatically; migrate it manually.*/
            class PreviouslyWarnedDelegate implements JavaDelegate {

                @JobWorker(type = "previouslyWarnedDelegate", autoComplete = true)
                public Map<String, Object> executeJob(ActivatedJob job) throws Exception {
                    Map<String, Object> resultMap = new HashMap<>();
                    return resultMap;
                }

                @Override
                public void execute(DelegateExecution execution) throws Exception {
                    execution.setVariable("done", true);
                }
            }
            """,
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;

            import java.util.HashMap;
            import java.util.Map;

            class PreviouslyWarnedDelegate {

                @JobWorker(type = "previouslyWarnedDelegate", autoComplete = true)
                public Map<String, Object> executeJobMigrated(ActivatedJob job) throws Exception {
                    Map<String, Object> resultMap = new HashMap<>();
                    resultMap.put("done", true);
                    return resultMap;
                }
            }
            """));
  }

  @Test
  void doesNotReattachDelegateContractToChildAfterBaseMigration() {
    rewriteRun(
        spec -> spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes"),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class Base implements JavaDelegate {

                @Override
                public void execute(DelegateExecution execution) throws Exception {
                    execution.setVariable("done", true);
                }
            }

            class Child extends Base {
            }
            """,
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;

            import java.util.HashMap;
            import java.util.Map;

            abstract class Base {

                @JobWorker(type = "base", autoComplete = true)
                public Map<String, Object> executeJobMigrated(ActivatedJob job) throws Exception {
                    Map<String, Object> resultMap = new HashMap<>();
                    resultMap.put("done", true);
                    return resultMap;
                }
            }

            /* Neither execute(DelegateExecution) nor executeJob(ActivatedJob) was found. The delegate body could not be copied automatically; migrate it manually.*/
            class Child extends Base {
            }
            """));
  }

  @Test
  void selectsActivatedJobOverloadWhenExecuteJobHasHelperOverload() {
    rewriteRun(
        spec -> spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes"),
        java(
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;
            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            import java.util.HashMap;
            import java.util.Map;

            class OverloadedExecuteJobDelegate implements JavaDelegate {

            @JobWorker(type = "overloadedExecuteJobDelegate", autoComplete = true)
            public Map<String, Object> executeJob(ActivatedJob job) throws Exception {
                Map<String, Object> resultMap = new HashMap<>();
                return resultMap;
            }

            public Map<String, Object> executeJob(String value) {
                Map<String, Object> helperResult = new HashMap<>();
                return helperResult;
            }

            public void execute(String value) {}

            @Override
            public void execute(DelegateExecution execution) throws Exception {
                execution.setVariable("done", true);
            }
            }
            """,
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;

            import java.util.HashMap;
            import java.util.Map;

            class OverloadedExecuteJobDelegate {

            @JobWorker(type = "overloadedExecuteJobDelegate", autoComplete = true)
            public Map<String, Object> executeJobMigrated(ActivatedJob job) throws Exception {
                Map<String, Object> resultMap = new HashMap<>();
                resultMap.put("done", true);
                return resultMap;
            }

            public Map<String, Object> executeJob(String value) {
                Map<String, Object> helperResult = new HashMap<>();
                return helperResult;
            }

            public void execute(String value) {}
            }
            """));
  }

  @Test
  void ignoresExecuteJobMigratedOverloadWhenDetectingAlreadyMigratedMethod() {
    rewriteRun(
        spec -> spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes"),
        java(
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;
            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            import java.util.HashMap;
            import java.util.Map;

            class OverloadedMigratedMethodDelegate implements JavaDelegate {

            @JobWorker(type = "overloadedMigratedMethodDelegate", autoComplete = true)
            public Map<String, Object> executeJob(ActivatedJob job) throws Exception {
                Map<String, Object> resultMap = new HashMap<>();
                return resultMap;
            }

            public Map<String, Object> executeJobMigrated(String value) {
                Map<String, Object> helperResult = new HashMap<>();
                return helperResult;
            }

            @Override
            public void execute(DelegateExecution execution) throws Exception {
                execution.setVariable("done", true);
            }
            }
            """,
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;

            import java.util.HashMap;
            import java.util.Map;

            class OverloadedMigratedMethodDelegate {

            @JobWorker(type = "overloadedMigratedMethodDelegate", autoComplete = true)
            public Map<String, Object> executeJobMigrated(ActivatedJob job) throws Exception {
                Map<String, Object> resultMap = new HashMap<>();
                resultMap.put("done", true);
                return resultMap;
            }

            public Map<String, Object> executeJobMigrated(String value) {
                Map<String, Object> helperResult = new HashMap<>();
                return helperResult;
            }
            }
            """));
  }

  @Test
  void preservesDelegateContractOnBaseReferencedByUnmigratedChild() {
    rewriteRun(
        spec -> spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes"),
        java(
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;
            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            import java.util.Map;

            abstract class Base implements JavaDelegate {

            void retry(DelegateExecution execution) throws Exception {
                execute(execution);
            }
            }

            class UnmigratableChild extends Base {

            @JobWorker(type = "unmigratableChild")
            public Map<String, Object> executeJob(ActivatedJob job) {
                return null;
            }

            @Override
            public void execute(DelegateExecution execution) throws Exception {
                execution.setVariable("done", true);
            }
            }
            """,
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;
            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            import java.util.Map;

            abstract class Base implements JavaDelegate {

            void retry(DelegateExecution execution) throws Exception {
                execute(execution);
            }
            }

            /* Could not copy delegate body: execute(DelegateExecution) or executeJob(ActivatedJob) is not in the expected shape. The delegate body could not be copied automatically; migrate the logic manually.*/
            class UnmigratableChild extends Base implements JavaDelegate {

            @JobWorker(type = "unmigratableChild")
            public Map<String, Object> executeJob(ActivatedJob job) {
                return null;
            }

            @Override
            public void execute(DelegateExecution execution) throws Exception {
                execution.setVariable("done", true);
            }
            }
            """));
  }

  @Test
  void preservesExecutionListenerContractWhenBaseCallsNotify() {
    rewriteRun(
        spec ->
            spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes")
                .expectedCyclesThatMakeChanges(0),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.ExecutionListener;

            abstract class BaseListener implements ExecutionListener {

            void retry(DelegateExecution execution) throws Exception {
                notify(execution);
            }
            }
            """));
  }

  @Test
  void preservesDelegateContractWhenBaseCallsExecuteWithNull() {
    rewriteRun(
        spec ->
            spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes")
                .expectedCyclesThatMakeChanges(0),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class Base implements JavaDelegate {

                void retry() throws Exception {
                    execute(null);
                }
            }
            """));
  }

  @Test
  void preservesMigratedDelegateOverrideRequiredByAbstractBase() {
    rewriteRun(
        spec -> spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes"),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class Base implements JavaDelegate {

                void retry(DelegateExecution execution) throws Exception {
                    execute(execution);
                }
            }
            """),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;

            class Child extends Base {

                @Override
                public void execute(DelegateExecution execution) throws Exception {
                    execution.setVariable("done", true);
                }
            }
            """,
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;
            import org.camunda.bpm.engine.delegate.DelegateExecution;

            import java.util.HashMap;
            import java.util.Map;

            class Child extends Base {

                @Override
                public void execute(DelegateExecution execution) throws Exception {
                    execution.setVariable("done", true);
                }

                @JobWorker(type = "child", autoComplete = true)
                public Map<String, Object> executeJobMigrated(ActivatedJob job) throws Exception {
                    Map<String, Object> resultMap = new HashMap<>();
                    resultMap.put("done", true);
                    return resultMap;
                }
            }
            """));
  }

  @Test
  void preservesMigratedExecutionListenerOverrideRequiredByAbstractBase() {
    rewriteRun(
        spec -> spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes"),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.ExecutionListener;

            abstract class BaseListener implements ExecutionListener {

                void retry(DelegateExecution execution) {
                    notify(execution);
                }
            }
            """),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.ExecutionListener;

            class ChildListener extends BaseListener implements ExecutionListener {

                @Override
                public void notify(DelegateExecution execution) {
                    execution.setVariable("done", true);
                }
            }
            """,
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;
            import org.camunda.bpm.engine.delegate.DelegateExecution;

            import java.util.HashMap;
            import java.util.Map;

            class ChildListener extends BaseListener {

                @Override
                public void notify(DelegateExecution execution) {
                    execution.setVariable("done", true);
                }

                @JobWorker(type = "childListener", autoComplete = true)
                public Map<String, Object> executeJobMigrated(ActivatedJob job) throws Exception {
                    Map<String, Object> resultMap = new HashMap<>();
                    resultMap.put("done", true);
                    return resultMap;
                }
            }
            """));
  }

  @Test
  void preservesDelegateAndListenerContractsUsedAsThisValues() {
    rewriteRun(
        spec ->
            spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes")
                .expectedCyclesThatMakeChanges(0),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.ExecutionListener;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class DelegateBase implements JavaDelegate {

                private JavaDelegate callback = this;

                JavaDelegate callback() {
                    return this;
                }
            }

            abstract class ListenerBase implements ExecutionListener {

                private ExecutionListener callback = this;

                ExecutionListener callback() {
                    return this;
                }
            }
            """));
  }

  @Test
  void preservesQualifiedOuterContractUsesButNotIndependentNestedDelegateUses() {
    rewriteRun(
        spec -> spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes"),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.ExecutionListener;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class OuterDelegate implements JavaDelegate {

                class Callback {
                    void retry() throws Exception {
                        OuterDelegate.this.execute(null);
                    }

                    JavaDelegate callback() {
                        return OuterDelegate.this::execute;
                    }
                }
            }

            abstract class OuterListener implements ExecutionListener {

                class Callback {
                    void retry(DelegateExecution execution) throws Exception {
                        OuterListener.this.notify(execution);
                    }

                    ExecutionListener callback() {
                        return OuterListener.this::notify;
                    }
                }
            }

            abstract class IndependentOuter implements JavaDelegate {

                static abstract class NestedDelegate implements JavaDelegate {
                    void retry() throws Exception {
                        execute(null);
                    }
                }
            }
            """,
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.ExecutionListener;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class OuterDelegate implements JavaDelegate {

                class Callback {
                    void retry() throws Exception {
                        OuterDelegate.this.execute(null);
                    }

                    JavaDelegate callback() {
                        return OuterDelegate.this::execute;
                    }
                }
            }

            abstract class OuterListener implements ExecutionListener {

                class Callback {
                    void retry(DelegateExecution execution) throws Exception {
                        OuterListener.this.notify(execution);
                    }

                    ExecutionListener callback() {
                        return OuterListener.this::notify;
                    }
                }
            }

            abstract class IndependentOuter {

                static abstract class NestedDelegate implements JavaDelegate {
                    void retry() throws Exception {
                        execute(null);
                    }
                }
            }
            """));
  }

  @Test
  void preservesDelegateContractOnBaseUsedByMigratedDescendant() {
    rewriteRun(
        spec -> spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes"),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class Base implements JavaDelegate {
            }

            class Child extends Base {

                @Override
                public void execute(DelegateExecution execution) throws Exception {
                    execution.setVariable("done", true);
                }

                void retry(DelegateExecution execution) throws Exception {
                    execute(execution);
                }
            }
            """,
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;
            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            import java.util.HashMap;
            import java.util.Map;

            abstract class Base implements JavaDelegate {
            }

            class Child extends Base {

                @Override
                public void execute(DelegateExecution execution) throws Exception {
                    execution.setVariable("done", true);
                }

                void retry(DelegateExecution execution) throws Exception {
                    execute(execution);
                }

                @JobWorker(type = "child", autoComplete = true)
                public Map<String, Object> executeJobMigrated(ActivatedJob job) throws Exception {
                    Map<String, Object> resultMap = new HashMap<>();
                    resultMap.put("done", true);
                    return resultMap;
                }
            }
            """));
  }

  @Test
  void preservesListenerContractOnBaseUsedByChild() {
    rewriteRun(
        spec -> spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes"),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.ExecutionListener;

            abstract class BaseListener implements ExecutionListener {
            }

            class ChildListener extends BaseListener {

                @Override
                public void notify(DelegateExecution execution) {
                    execution.setVariable("done", true);
                }

                void retry(DelegateExecution execution) throws Exception {
                    notify(execution);
                }
            }
            """,
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;
            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.ExecutionListener;

            import java.util.HashMap;
            import java.util.Map;

            abstract class BaseListener implements ExecutionListener {
            }

            class ChildListener extends BaseListener {

                @Override
                public void notify(DelegateExecution execution) {
                    execution.setVariable("done", true);
                }

                void retry(DelegateExecution execution) throws Exception {
                    notify(execution);
                }

                @JobWorker(type = "childListener", autoComplete = true)
                public Map<String, Object> executeJobMigrated(ActivatedJob job) throws Exception {
                    Map<String, Object> resultMap = new HashMap<>();
                    resultMap.put("done", true);
                    return resultMap;
                }
            }
            """));
  }

  @Test
  void preservesDelegateContractForCallsFromOtherSourceClasses() {
    rewriteRun(
        spec ->
            spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes")
                .expectedCyclesThatMakeChanges(0),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class Base implements JavaDelegate {
            }
            """),
        java(
            """
            package org.camunda.community.migration.example;

            class DelegateInvoker {
                void invoke(Base base) throws Exception {
                    base.execute(null);
                }
            }
            """));
  }

  @Test
  void preservesDelegateContractForReturnedBaseFromOtherSourceClasses() {
    rewriteRun(
        spec ->
            spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes")
                .expectedCyclesThatMakeChanges(0),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class Base implements JavaDelegate {
            }
            """),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.JavaDelegate;

            class DelegateFactory {
                JavaDelegate asDelegate(Base base) {
                    return base;
                }
            }
            """));
  }

  @Test
  void preservesDelegateContractForContractTypedVariableFromOtherSourceClasses() {
    rewriteRun(
        spec ->
            spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes")
                .expectedCyclesThatMakeChanges(0),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class Base implements JavaDelegate {
            }
            """),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.JavaDelegate;

            class DelegateFactory {
                JavaDelegate asDelegate(Base base) {
                    JavaDelegate callback = base;
                    return callback;
                }
            }
            """));
  }

  @Test
  void preservesDelegateContractForContractTypedAssignmentFromOtherSourceClasses() {
    rewriteRun(
        spec ->
            spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes")
                .expectedCyclesThatMakeChanges(0),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class Base implements JavaDelegate {
            }
            """),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.JavaDelegate;

            class DelegateHolder {
                private JavaDelegate callback;

                void setCallback(Base base) {
                    callback = base;
                }
            }
            """));
  }

  @Test
  void preservesListenerContractForCallsFromOtherSourceClasses() {
    rewriteRun(
        spec ->
            spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes")
                .expectedCyclesThatMakeChanges(0),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.ExecutionListener;

            abstract class BaseListener implements ExecutionListener {
            }
            """),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;

            class ListenerInvoker {
                void invoke(BaseListener listener, DelegateExecution execution) {
                    listener.notify(execution);
                }
            }
            """));
  }

  @Test
  void preservesMigratedOverrideRequiredByWarningPreservedAbstractBase() {
    rewriteRun(
        spec -> spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes"),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class Base implements JavaDelegate {

                @Override
                public abstract void execute(DelegateExecution execution) throws Exception;
            }
            """,
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;
            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            import java.util.HashMap;
            import java.util.Map;

            /* Could not copy delegate body: execute(DelegateExecution) or executeJob(ActivatedJob) is not in the expected shape. The delegate body could not be copied automatically; migrate the logic manually.*/
            abstract class Base implements JavaDelegate {

                @Override
                public abstract void execute(DelegateExecution execution) throws Exception;

                @JobWorker(type = "base", autoComplete = true)
                public Map<String, Object> executeJob(ActivatedJob job) throws Exception {
                    Map<String, Object> resultMap = new HashMap<>();
                    return resultMap;
                }
            }
            """),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;

            class Child extends Base {

                @Override
                public void execute(DelegateExecution execution) throws Exception {
                    execution.setVariable("done", true);
                }
            }
            """,
            """
            package org.camunda.community.migration.example;

            import io.camunda.client.annotation.JobWorker;
            import io.camunda.client.api.response.ActivatedJob;
            import org.camunda.bpm.engine.delegate.DelegateExecution;

            import java.util.HashMap;
            import java.util.Map;

            class Child extends Base {

                @Override
                public void execute(DelegateExecution execution) throws Exception {
                    execution.setVariable("done", true);
                }

                @JobWorker(type = "child", autoComplete = true)
                public Map<String, Object> executeJobMigrated(ActivatedJob job) throws Exception {
                    Map<String, Object> resultMap = new HashMap<>();
                    resultMap.put("done", true);
                    return resultMap;
                }
            }
            """));
  }

  @Test
  void preservesUnqualifiedOuterCallsButNotIndependentNestedDelegateCalls() {
    rewriteRun(
        spec -> spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes"),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.ExecutionListener;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class OuterDelegate implements JavaDelegate {
                class Callback {
                    void retry() throws Exception {
                        execute(null);
                    }
                }
            }

            abstract class OuterListener implements ExecutionListener {
                class Callback {
                    void retry(DelegateExecution execution) {
                        notify(execution);
                    }
                }
            }

            abstract class IndependentOuter implements JavaDelegate {
                abstract class NestedDelegate implements JavaDelegate {
                    void retry() throws Exception {
                        execute(null);
                    }
                }
            }
            """,
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.ExecutionListener;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class OuterDelegate implements JavaDelegate {
                class Callback {
                    void retry() throws Exception {
                        execute(null);
                    }
                }
            }

            abstract class OuterListener implements ExecutionListener {
                class Callback {
                    void retry(DelegateExecution execution) {
                        notify(execution);
                    }
                }
            }

            abstract class IndependentOuter {
                abstract class NestedDelegate implements JavaDelegate {
                    void retry() throws Exception {
                        execute(null);
                    }
                }
            }
            """));
  }

  @Test
  void preservesDelegateContractPassedToExpandedVarargsMethod() {
    rewriteRun(
        spec ->
            spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes")
                .expectedCyclesThatMakeChanges(0),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class Base implements JavaDelegate {

                void retry() {
                    register(null, this);
                }

                private void register(JavaDelegate... callbacks) {}
            }
            """));
  }

  @Test
  void preservesDelegateContractPassedToExpandedVarargsConstructor() {
    rewriteRun(
        spec ->
            spec.recipeFromResources("io.camunda.migration.code.recipes.AllDelegateRecipes")
                .expectedCyclesThatMakeChanges(0),
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.engine.delegate.JavaDelegate;

            class Registry {
                Registry(JavaDelegate... callbacks) {}
            }

            abstract class Base implements JavaDelegate {

                void retry() {
                    new Registry(null, this);
                }
            }
            """));
  }
}
