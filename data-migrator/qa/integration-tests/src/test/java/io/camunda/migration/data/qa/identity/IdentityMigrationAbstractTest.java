/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.qa.identity;

import io.camunda.client.CamundaClient;
import io.camunda.migration.data.IdentityMigrator;
import io.camunda.migration.data.MigratorMode;
import io.camunda.migration.data.impl.clients.DbClient;
import io.camunda.migration.data.qa.AbstractMigratorTest;
import io.camunda.migration.data.qa.util.CamundaClusterHealthCheckListener;
import io.camunda.process.test.api.CamundaSpringProcessTest;
import org.camunda.bpm.engine.AuthorizationService;
import org.camunda.bpm.engine.IdentityService;
import org.camunda.bpm.engine.ProcessEngineConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;

@CamundaSpringProcessTest
@Import(CamundaClusterHealthCheckListener.class)
public class IdentityMigrationAbstractTest extends AbstractMigratorTest {

  @Autowired
  protected IdentityMigrator identityMigrator;

  @Autowired
  protected CamundaClient camundaClient;

  @Autowired
  protected IdentityService identityService;

  @Autowired
  protected DbClient dbClient;

  @Autowired
  protected AuthorizationService authorizationService;

  @Autowired
  protected IdentityTestHelper testHelper;

  @Autowired
  protected ProcessEngineConfiguration processEngineConfiguration;

  @BeforeEach
  public void setupOnce() {
    processEngineConfiguration.setValidateAuthResourceIdExists(false);
  }

  @AfterEach
  public void cleanup() {
    // reset migrator mode
    identityMigrator.setMode(MigratorMode.MIGRATE);

    // delete identities and authorizations
    identityService.createUserQuery().list().forEach(user -> identityService.deleteUser(user.getId()));
    identityService.createGroupQuery().list().forEach(group -> identityService.deleteGroup(group.getId()));
    identityService.createTenantQuery().list().forEach(tenant -> identityService.deleteTenant(tenant.getId()));
    authorizationService.createAuthorizationQuery().list().forEach(auth -> authorizationService.deleteAuthorization(auth.getId()));

    // clean mapping table
    dbClient.deleteAllMappings();
  }

}
