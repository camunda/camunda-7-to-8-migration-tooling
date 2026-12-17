/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.config.property;

public class C8Properties {

  protected DataSourceProperties dataSource = null;
  protected String deploymentDir = null;
  protected boolean autoAddMigratorListener = false;

  public DataSourceProperties getDataSource() {
    return dataSource;
  }

  public void setDataSource(DataSourceProperties dataSource) {
    this.dataSource = dataSource;
  }

  public String getDeploymentDir() {
    return deploymentDir;
  }

  public void setDeploymentDir(String deploymentDir) {
    this.deploymentDir = deploymentDir;
  }

  public boolean isAutoAddMigratorListener() {
    return autoAddMigratorListener;
  }

  public void setAutoAddMigratorListener(boolean autoAddMigratorListener) {
    this.autoAddMigratorListener = autoAddMigratorListener;
  }

}
