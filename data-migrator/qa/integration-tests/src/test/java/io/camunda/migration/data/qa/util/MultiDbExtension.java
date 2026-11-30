/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.qa.util;

import io.camunda.migration.data.config.property.MigratorProperties;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.testcontainers.containers.JdbcDatabaseContainer;
import org.testcontainers.mariadb.MariaDBContainer;
import org.testcontainers.mssqlserver.MSSQLServerContainer;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.oracle.OracleContainer;
import org.testcontainers.utility.DockerImageName;

public class MultiDbExtension implements BeforeAllCallback {

  /**
   * Cross-vendor profiles that require more than one database container: the profile name is
   * mapped to its C7 and C8 container keys, in that order.
   */
  protected static final Map<String, List<String>> CROSS_VENDOR_PROFILES =
      Map.of("sqlserver-to-postgresql", List.of("sqlserver", "postgresql"));

  /**
   * gvenzl Oracle images decompress their data files on first start, which can exceed the
   * Testcontainers default of 60 seconds on a fresh CI runner.
   */
  protected static final Duration ORACLE_STARTUP_TIMEOUT = Duration.ofMinutes(5);

  protected static final Logger LOGGER = LoggerFactory.getLogger(MultiDbExtension.class);
  protected static final int DATABASE_CONTAINER_STARTUP_ATTEMPTS = 3;
  protected static Map<String, JdbcDatabaseContainer<?>> containers = createContainers();

  static { // Start db container before initializing Spring context
    startContainer();
  }

  protected static void startContainer() {
    List<String> activeProfiles = SpringProfileResolver.getActiveProfiles();
    String dbProfile = activeProfiles.stream()
        .filter(profile -> containers.containsKey(profile) || CROSS_VENDOR_PROFILES.containsKey(profile))
        .findFirst()
        .orElse("default");
    LOGGER.info("Running tests with DB profile [{}]", dbProfile);
    List<String> containerKeys = CROSS_VENDOR_PROFILES.get(dbProfile);
    if (containerKeys == null) {
      // A single-vendor profile, or "default" for which no container exists.
      containerKeys = List.of(dbProfile);
    } else {
      for (String containerKey : containerKeys) {
        if (!containers.containsKey(containerKey)) {
          throw new IllegalStateException("Cross-vendor profile [" + dbProfile
              + "] requires unknown container [" + containerKey + "], available containers are "
              + containers.keySet());
        }
      }
    }
    for (String containerKey : containerKeys) {
      JdbcDatabaseContainer<?> container = containers.get(containerKey);
      if (container != null) {
        LOGGER.info("Starting container [{}]", containerKey);
        container.start();
      }
    }
    if (!"default".equals(dbProfile)) {
      setDataSourceConnectionProperties(containerKeys);
    }
  }

  protected static void setDataSourceConnectionProperties(List<String> containerKeys) {
    setDataSourceConnectionProperties("c7", containerKeys.get(0));
    setDataSourceConnectionProperties("c8", containerKeys.get(containerKeys.size() - 1));
  }

  protected static void setDataSourceConnectionProperties(String dataSource, String containerKey) {
    JdbcDatabaseContainer<?> container = getContainer(containerKey);
    String propertyPrefix = MigratorProperties.PREFIX + "." + dataSource + ".data-source.";
    System.setProperty(propertyPrefix + "jdbc-url", container.getJdbcUrl());
    System.setProperty(propertyPrefix + "driver-class-name", container.getDriverClassName());
    System.setProperty(propertyPrefix + "username", container.getUsername());
    System.setProperty(propertyPrefix + "password", container.getPassword());
  }

  /**
   * Returns the JDBC URL for a started database container.
   *
   * @param containerKey the key used in the container registry
   * @return the container's JDBC URL, including its mapped host port
   * @throws IllegalArgumentException if the container key is unknown
   */
  public static String getJdbcUrl(String containerKey) {
    return getContainer(containerKey).getJdbcUrl();
  }

  protected static JdbcDatabaseContainer<?> getContainer(String containerKey) {
    JdbcDatabaseContainer<?> container = containers.get(containerKey);
    if (container == null) {
      throw new IllegalArgumentException("Unknown database container [" + containerKey + "]");
    }
    return container;
  }

  protected static PostgreSQLContainer createPostgreSQLContainer() {
    PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18")
        .withDatabaseName("process-engine")
        .withUsername("camunda")
        .withPassword("camunda")
        .withReuse(true)
        .withCommand("postgres", "-c", "max_connections=200")
        .withExposedPorts(5432);
    return postgres;
  }

  protected static PostgreSQLContainer createPostgreSQL15Container() {
    PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:15")
        .withDatabaseName("process-engine")
        .withUsername("camunda")
        .withPassword("camunda")
        .withReuse(true)
        .withCommand("postgres", "-c", "max_connections=200")
        .withExposedPorts(5432);
    return postgres;
  }

  protected static OracleContainer createOracleContainer() {
    OracleContainer oracle = new OracleContainer("gvenzl/oracle-free:23")
        .withDatabaseName("ORCLDB")
        .withUsername("camunda")
        .withPassword("camunda")
        .withReuse(true)
        .withStartupTimeout(ORACLE_STARTUP_TIMEOUT)
        .withExposedPorts(1521);
    return oracle;
  }

  protected static OracleContainer createOracle19Container() {
    DockerImageName oracleImage = DockerImageName.parse("gvenzl/oracle-xe:18")
        .asCompatibleSubstituteFor("gvenzl/oracle-free");
    OracleContainer oracle = new OracleContainer(oracleImage)
        .withDatabaseName("ORCLDB")
        .withUsername("camunda")
        .withPassword("camunda")
        .withReuse(true)
        .withStartupTimeout(ORACLE_STARTUP_TIMEOUT)
        .withExposedPorts(1521);
    return oracle;
  }

  protected static MySQLContainer createMySQLContainer() {
    MySQLContainer mysql = new MySQLContainer("mysql:8.0")
        .withDatabaseName("process-engine")
        .withUsername("camunda")
        .withPassword("camunda")
        .withConfigurationOverride("mysql-conf")
        .withExposedPorts(3306);
    return mysql;
  }

  protected static MariaDBContainer createMariaDBContainer() {
    MariaDBContainer mariadb = new MariaDBContainer("mariadb:11.8")
        .withDatabaseName("process-engine")
        .withUsername("camunda")
        .withPassword("camunda")
        .withConfigurationOverride("mariadb-conf")
        .withExposedPorts(3306);
    return mariadb;
  }

  protected static MariaDBContainer createMariaDB10Container() {
    // MariaDB 10.6 ships without TLS, but Connector/J 4 requires TLS by default.
    MariaDBContainer mariadb = new MariaDBContainer("mariadb:10.6")
        .withDatabaseName("process-engine")
        .withUsername("camunda")
        .withPassword("camunda")
        .withUrlParam("sslMode", "disable")
        .withConfigurationOverride("mariadb-conf")
        .withExposedPorts(3306);
    return mariadb;
  }

  protected static MSSQLServerContainer createSQLServerContainer() {
    MSSQLServerContainer sqlserver = new MSSQLServerContainer("mcr.microsoft.com/mssql/server:2022-latest")
        .withPassword("Camunda123!")
        .withExposedPorts(1433)
        .acceptLicense();
    return sqlserver;
  }

  protected static Map<String, JdbcDatabaseContainer<?>> createContainers() {
    Map<String, JdbcDatabaseContainer<?>> containers = new HashMap<>();
    containers.putIfAbsent("postgresql", createPostgreSQLContainer());
    containers.putIfAbsent("postgresql-15", createPostgreSQL15Container());
    containers.putIfAbsent("oracle", createOracleContainer());
    containers.putIfAbsent("oracle-19", createOracle19Container());
    containers.putIfAbsent("mysql", createMySQLContainer());
    containers.putIfAbsent("mariadb", createMariaDBContainer());
    containers.putIfAbsent("mariadb-10", createMariaDB10Container());
    containers.putIfAbsent("sqlserver", createSQLServerContainer());
    containers.values()
        .forEach(container -> container.setStartupAttempts(DATABASE_CONTAINER_STARTUP_ATTEMPTS));
    return containers;
  }

  @Override
  public void beforeAll(ExtensionContext context) {
    Environment env = SpringExtension.getApplicationContext(context).getEnvironment();
    LOGGER.info("C7 jdbc-url set to [{}]", env.getProperty(MigratorProperties.PREFIX + ".c7.data-source.jdbc-url"));
    LOGGER.info("C8 jdbc-url set to [{}]", env.getProperty(MigratorProperties.PREFIX + ".c8.data-source.jdbc-url"));
  }
}
