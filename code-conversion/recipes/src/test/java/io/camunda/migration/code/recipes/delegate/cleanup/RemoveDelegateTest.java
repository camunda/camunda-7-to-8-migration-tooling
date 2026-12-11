/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.code.recipes.delegate.cleanup;

import static org.openrewrite.java.Assertions.java;

import io.camunda.migration.code.recipes.delegate.CleanupDelegateRecipe;
import org.junit.jupiter.api.Test;
import org.openrewrite.test.RewriteTest;

class RemoveDelegateTest implements RewriteTest {

  @Test
  void RemoveDelegateTest() {
    rewriteRun(
        spec -> spec.recipe(new CleanupDelegateRecipe()),
        java(
"""
package org.camunda.conversion.java_delegates.handling_process_variables;

import io.camunda.client.annotation.JobWorker;
import io.camunda.client.api.response.ActivatedJob;
import org.camunda.bpm.engine.delegate.DelegateExecution;
import org.camunda.bpm.engine.delegate.JavaDelegate;
import org.camunda.bpm.engine.variable.Variables;
import org.camunda.bpm.engine.variable.value.IntegerValue;
import org.camunda.bpm.engine.variable.value.StringValue;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Component
public class RetrievePaymentAdapter implements JavaDelegate {

    @Override
    public void execute(DelegateExecution execution) {
        IntegerValue typedAmount = execution.getVariableTyped("amount");
        int amount = typedAmount.getValue();
        // do something...
        StringValue typedTransactionId = Variables.stringValue("TX12345");
        execution.setVariable("transactionId", typedTransactionId);
    }

    @JobWorker(type = "retrievePaymentAdapter", autoComplete = true)
    public Map<String, Object> executeJob(ActivatedJob job) throws Exception {
        Map<String, Object> resultMap = new HashMap<>();
        return resultMap;
    }
}
""",
"""
package org.camunda.conversion.java_delegates.handling_process_variables;

import io.camunda.client.annotation.JobWorker;
import io.camunda.client.api.response.ActivatedJob;
import org.camunda.bpm.engine.variable.Variables;
import org.camunda.bpm.engine.variable.value.IntegerValue;
import org.camunda.bpm.engine.variable.value.StringValue;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

@Component
public class RetrievePaymentAdapter {

    @JobWorker(type = "retrievePaymentAdapter", autoComplete = true)
    public Map<String, Object> executeJob(ActivatedJob job) throws Exception {
        Map<String, Object> resultMap = new HashMap<>();
        return resultMap;
    }
}
"""));
  }

  @Test
  void preservesExecuteOnClassWithoutDelegateInterface() {
    rewriteRun(
        spec -> spec.recipe(new CleanupDelegateRecipe()),
        java(
"""
package org.camunda.conversion.java_delegates.handling_process_variables;

import io.camunda.client.api.response.ActivatedJob;
import io.camunda.client.annotation.JobWorker;
import org.camunda.bpm.engine.delegate.DelegateExecution;
import org.camunda.bpm.engine.delegate.JavaDelegate;
import org.camunda.bpm.engine.variable.Variables;
import org.camunda.bpm.engine.variable.value.IntegerValue;
import org.camunda.bpm.engine.variable.value.StringValue;
import org.springframework.stereotype.Component;

@Component
public class RetrievePaymentAdapterNotExtended  {

    public void execute(DelegateExecution execution) {
        IntegerValue typedAmount = execution.getVariableTyped("amount");
        int amount = typedAmount.getValue();
        // do something...
        StringValue typedTransactionId = Variables.stringValue("TX12345");
        execution.setVariable("transactionId", typedTransactionId);
    }
}
"""));
  }

  @Test
  void preservesExecuteOverloadsInsideNestedDelegates() {
    rewriteRun(
        spec -> spec.recipe(new CleanupDelegateRecipe()),
        java(
            """
            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            class Holder {
                void execute() {}

                class Nested implements JavaDelegate {
                    @Override
                    public void execute(DelegateExecution execution) {}

                    void execute() {}

                    void execute(String value) {}
                }
            }
            """,
            """
            class Holder {
                void execute() {}

                class Nested {

                    void execute() {}

                    void execute(String value) {}
                }
            }
            """));
  }

  @Test
  void keepsDelegateExecutionImportForSurvivingMethods() {
    rewriteRun(
        spec -> spec.recipe(new CleanupDelegateRecipe()),
        java(
            """
            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            class Holder {
                void use(DelegateExecution execution) {}

                class Nested implements JavaDelegate {
                    @Override
                    public void execute(DelegateExecution execution) {}

                    void execute(DelegateExecution execution, String value) {}
                }
            }
            """,
            """
            import org.camunda.bpm.engine.delegate.DelegateExecution;

            class Holder {
                void use(DelegateExecution execution) {}

                class Nested {

                    void execute(DelegateExecution execution, String value) {}
                }
            }
            """));
  }

  @Test
  void removesExecuteFromClassInheritingJavaDelegate() {
    rewriteRun(
        spec -> spec.recipe(new CleanupDelegateRecipe()),
        java(
            """
            import org.camunda.bpm.engine.delegate.DelegateExecution;
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class BaseDelegate implements JavaDelegate {
                @Override
                public void execute(DelegateExecution execution) {}
            }

            class InheritedDelegate extends BaseDelegate {
                @Override
                public void execute(DelegateExecution execution) {}
            }
            """,
            """
            abstract class BaseDelegate {
            }

            class InheritedDelegate extends BaseDelegate {
            }
            """));
  }

  @Test
  void preservesDelegateContractUsedByMethodReference() {
    rewriteRun(
        spec -> spec.recipe(new CleanupDelegateRecipe()),
        java(
            """
            import org.camunda.bpm.engine.delegate.JavaDelegate;

            abstract class DelegateBase implements JavaDelegate {

                JavaDelegate callback() {
                    return this::execute;
                }
            }
            """));
  }
}
