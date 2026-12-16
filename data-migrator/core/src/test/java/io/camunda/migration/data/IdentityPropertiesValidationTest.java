/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data;

import static io.camunda.migration.data.impl.logging.ConfigurationLogs.INVALID_IDENTITY_PROPERTIES_ERROR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.properties.bind.validation.BindValidationException;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * The application is started in a self-contained way (rather than via {@code @SpringBootTest}) so the
 * intentionally-failing context never enters Spring's test context cache.
 */
@ExtendWith(OutputCaptureExtension.class)
class IdentityPropertiesValidationTest {

  @Test
  void shouldReportInvalidSkipPropertyCombinationOnStartup(CapturedOutput output) {
    assertThatThrownBy(() -> new SpringApplicationBuilder(TestApp.class)
        .web(WebApplicationType.NONE)
        .properties(
            "camunda.migrator.c7.data-source.jdbc-url=jdbc:h2:mem:migrator-identity-validation",
            "camunda.migrator.identity.skip-users=false",
            "camunda.migrator.identity.skip-groups=true")
        .run())
        .rootCause()
        .isInstanceOf(BindValidationException.class)
        .hasMessageContaining(INVALID_IDENTITY_PROPERTIES_ERROR);

    assertThat(output)
        .contains("APPLICATION FAILED TO START")
        .contains("Property: camunda.migrator.identity.skip-groups")
        .contains("Reason: " + INVALID_IDENTITY_PROPERTIES_ERROR)
        .doesNotContain("combinationValid");
  }

}
