/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.code.recipes.external.prepare;

import static org.openrewrite.java.Assertions.java;

import io.camunda.migration.code.recipes.external.PrepareJobWorkerBeneathExternalWorkerRecipe;
import org.junit.jupiter.api.Test;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

class InsertJobWorkerForExternalWorkerTest implements RewriteTest {

  @Override
  public void defaults(RecipeSpec spec) {
    spec.recipes(new PrepareJobWorkerBeneathExternalWorkerRecipe())
        .parser(JavaParser.fromJavaVersion().classpath(JavaParser.runtimeClasspath()));
  }

  @Test
  void doesNotInsertJobWorkerForExecuteOverload() {
    rewriteRun(
        java(
            """
            package org.camunda.community.migration.example;

            import org.camunda.bpm.client.task.ExternalTask;

            class HelperWithExecuteOverload {
                ExternalTask task;

                void execute(String value) {}
            }
            """));
  }
}
