/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.qa.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import com.zaxxer.hikari.HikariDataSource;
import io.camunda.migration.data.qa.util.MultiDbExtension;
import io.camunda.migration.data.qa.util.SpringProfileResolver;
import io.camunda.migration.data.qa.util.WithMultiDb;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import javax.sql.DataSource;
import liquibase.integration.spring.SpringLiquibase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.DefaultResourceLoader;

/**
 * Tests for upgrading the migration schema from previous versions.
 *
 * <p>This test verifies that existing migration mappings are properly preserved when upgrading
 * from the 0.1.0 schema (where C8_KEY is BIGINT) to the 0.3.0 schema (where C8_KEY is VARCHAR),
 * when the SKIP_REASON column is widened to store all skip reasons of an entity, and when the
 * indices backing the lookups by type are added.
 *
 * <p>The test is database-independent and runs on all supported databases including H2, PostgreSQL,
 * Oracle, MySQL, MariaDB, and SQL Server. The database configuration is determined by the active
 * Maven profile.
 */
@WithMultiDb
public class UpgradeSchemaTest {

  protected static final String PREFIX = "UPG_";
  protected static final String MIGRATION_MAPPING_TABLE = PREFIX + "MIGRATION_MAPPING";
  protected static final String PREFIXED_CHANGELOG_TABLE = PREFIX + "DATABASECHANGELOG";
  protected static final String PREFIXED_CHANGELOG_LOCK_TABLE = PREFIX + "DATABASECHANGELOGLOCK";
  protected static final String SHARED_CHANGELOG_TABLE = "DATABASECHANGELOG";
  protected static final String OTHER_CHANGELOG_PATH = "db/changelog/upgrade-schema-test/other-changelog.xml";
  protected static final String OTHER_CHANGELOG_TABLE = "UPGRADE_TEST_OTHER";

  protected static String activeProfile;
  protected static DatabaseConfig dbConfig;

  protected HikariDataSource durableDataSource;

  @BeforeEach
  public void setupDatabase() throws SQLException {
    List<String> profiles = SpringProfileResolver.getActiveProfiles();
    activeProfile = profiles.stream()
        .filter(p -> List.of("postgresql", "postgresql-15", "oracle", "oracle-19", "mysql", "mariadb", "mariadb-10", "sqlserver")
            .contains(p))
        .findFirst()
        .orElse("h2");

    // Configure database connection based on active profile
    // For non-H2 databases, use the JDBC URLs exposed by MultiDbExtension
    switch (activeProfile) {
      case "postgresql":
        dbConfig = createPostgreSqlConfig(MultiDbExtension.getJdbcUrl("postgresql"));
        break;
      case "postgresql-15":
        dbConfig = createPostgreSqlConfig(MultiDbExtension.getJdbcUrl("postgresql-15"));
        break;
      case "oracle":
        dbConfig = createOracleConfig(MultiDbExtension.getJdbcUrl("oracle"));
        break;
      case "oracle-19":
        dbConfig = createOracleConfig(MultiDbExtension.getJdbcUrl("oracle-19"));
        break;
      case "mysql":
        dbConfig = createMySqlConfig(MultiDbExtension.getJdbcUrl("mysql"));
        break;
      case "mariadb":
        dbConfig = createMariaDbConfig(MultiDbExtension.getJdbcUrl("mariadb"));
        break;
      case "mariadb-10":
        dbConfig = createMariaDbConfig(MultiDbExtension.getJdbcUrl("mariadb-10"));
        break;
      case "sqlserver":
        dbConfig = createSqlServerConfig(MultiDbExtension.getJdbcUrl("sqlserver"));
        break;
      default: // h2
        dbConfig = createH2Config();
    }
    durableDataSource = createDurableDataSource();
    cleanupDatabase(durableDataSource);
  }

  @AfterEach
  public void tearDown() {
    closeAndCleanupDataSource(durableDataSource);
  }

  @Test
  public void shouldUpgradeSchemaFromV010ToV030() throws Exception {
    // given: a database with only the 0.1.0 changelog applied (simulating an existing installation)

    applyChangelog(durableDataSource, "classpath:db/changelog/migrator/db.0.1.0.xml");

    // and: the C8_KEY column is BIGINT (confirming the 0.1.0 schema state)
    if (!activeProfile.equals("oracle") && !activeProfile.equals("oracle-19")) {
      assertThat(getColumnJdbcType(durableDataSource, MIGRATION_MAPPING_TABLE, "C8_KEY")).as(
          "C8_KEY should be BIGINT in schema version 0.1.0").isEqualTo(Types.BIGINT);
    } else {
      // Oracle's metadata reports NUMBER(19,0) as Types.NUMERIC
      assertThat(getColumnJdbcType(durableDataSource, MIGRATION_MAPPING_TABLE, "C8_KEY"))
          .as("C8_KEY should be NUMERIC in Oracle for schema version 0.1.0")
          .isEqualTo(Types.NUMERIC);
    }

    // and: existing data is inserted using the 0.1.0 BIGINT format for C8_KEY
    insertRowWithBigIntKey(durableDataSource, "test-c7-id-1", 123456789L, "RUNTIME_PROCESS_INSTANCE");
    insertRowWithBigIntKey(durableDataSource, "test-c7-id-2", null, "RUNTIME_PROCESS_INSTANCE");

    // when: the master changelog is applied (simulating the 0.3.0 migrator startup with auto-ddl=true)
    // Liquibase detects 0.1.0 changesets are already applied and only runs the 0.3.0 changesets
    applyChangelog(durableDataSource, "classpath:db/changelog/migrator/db.changelog-master.yaml");

    // then: the C8_KEY column is now VARCHAR(255) after the 0.3.0 upgrade
    assertThat(getColumnJdbcType(durableDataSource, MIGRATION_MAPPING_TABLE, "C8_KEY"))
        .as("C8_KEY should be VARCHAR after schema upgrade to 0.3.0")
        .isEqualTo(Types.VARCHAR);

    // and: pre-existing data with a numeric C8_KEY is preserved as its string representation
    assertThat(rowExists(durableDataSource, "test-c7-id-1", "123456789", "RUNTIME_PROCESS_INSTANCE"))
        .as("Pre-existing data should be preserved after schema upgrade from 0.1.0 to 0.3.0")
        .isTrue();

    // and: pre-existing data with a null C8_KEY is also preserved
    assertThat(rowExistsWithNullKey(durableDataSource, "test-c7-id-2", "RUNTIME_PROCESS_INSTANCE"))
        .as("Pre-existing data with null C8_KEY should be preserved after schema upgrade")
        .isTrue();
  }

  @Test
  public void shouldWidenSkipReasonColumnWhenUpgradingFromV030() throws Exception {
    // given: a database with the 0.3.0 schema applied (SKIP_REASON is VARCHAR(1024))
    applyChangelog(durableDataSource, "classpath:db/changelog/migrator/db.0.1.0.xml");
    applyChangelog(durableDataSource, "classpath:db/changelog/migrator/db.0.3.0.xml");
    assertThat(getColumnSize(durableDataSource, MIGRATION_MAPPING_TABLE, "SKIP_REASON")).isEqualTo(1024);

    // and: an existing skipped entity
    insertRowWithSkipReason(durableDataSource, "test-c7-id-1", "RUNTIME_PROCESS_INSTANCE", "Existing skip reason");

    // when: the master changelog is applied
    applyChangelog(durableDataSource, "classpath:db/changelog/migrator/db.changelog-master.yaml");

    // then: the SKIP_REASON column can hold multiple skip reasons
    assertThat(getColumnSize(durableDataSource, MIGRATION_MAPPING_TABLE, "SKIP_REASON"))
        .as("SKIP_REASON should be widened to store all skip reasons")
        .isEqualTo(4000);

    // and: the existing skip reason is preserved
    assertThat(findSkipReason(durableDataSource, "test-c7-id-1", "RUNTIME_PROCESS_INSTANCE"))
        .isEqualTo("Existing skip reason");
  }

  @Test
  public void shouldCreateLookupIndicesWhenUpgradingFromV030() throws Exception {
    // given: a database with the 0.3.0 schema applied
    applyChangelog(durableDataSource, "classpath:db/changelog/migrator/db.0.1.0.xml");
    applyChangelog(durableDataSource, "classpath:db/changelog/migrator/db.0.3.0.xml");
    assertThat(getIndexColumns(durableDataSource, MIGRATION_MAPPING_TABLE))
        .doesNotContainKeys(PREFIX + "IDX_MIGRATION_MAPPING_TYPE_KEY", PREFIX + "IDX_MIGRATION_MAPPING_TYPE_TIME");

    // when: the master changelog is applied
    applyChangelog(durableDataSource, "classpath:db/changelog/migrator/db.changelog-master.yaml");

    // then: the indices backing the lookups by type are created
    Map<String, List<String>> indices = getIndexColumns(durableDataSource, MIGRATION_MAPPING_TABLE);
    assertThat(indices)
        .containsEntry(PREFIX + "IDX_MIGRATION_MAPPING_TYPE_KEY", List.of("TYPE", "C8_KEY", "C7_ID"))
        .containsEntry(PREFIX + "IDX_MIGRATION_MAPPING_C8_KEY", List.of("C8_KEY"));
    if (activeProfile.startsWith("oracle")) {
      // Oracle indexes TIMESTAMP WITH TIME ZONE columns via a hidden SYS_EXTRACT_UTC virtual column
      assertThat(indices.get(PREFIX + "IDX_MIGRATION_MAPPING_TYPE_TIME"))
          .hasSize(2)
          .first()
          .isEqualTo("TYPE");
    } else {
      assertThat(indices).containsEntry(PREFIX + "IDX_MIGRATION_MAPPING_TYPE_TIME", List.of("TYPE", "CREATE_TIME"));
    }
  }

  @Test
  public void shouldKeepTablesAndChangelogHistoryOfOtherChangelogsConsistentOnCleanup() throws Exception {
    // given: another changelog that uses the shared DATABASECHANGELOG table has been applied
    applyOtherChangelog(durableDataSource);
    applyChangelog(durableDataSource, "classpath:db/changelog/migrator/db.changelog-master.yaml");

    try {
      // when: the database is cleaned up
      cleanupDatabase(durableDataSource);

      // then: the tables created by this test are gone
      assertThat(tableExistsIn(durableDataSource, MIGRATION_MAPPING_TABLE)).isFalse();
      assertThat(tableExistsIn(durableDataSource, PREFIXED_CHANGELOG_TABLE)).isFalse();

      // and: the other changelog still has its table together with its history
      boolean otherTableExists = tableExistsIn(durableDataSource, OTHER_CHANGELOG_TABLE);
      int otherHistoryEntries = countChangelogEntries(durableDataSource, OTHER_CHANGELOG_PATH);
      assertThat(otherTableExists)
          .as("Table and history of the other changelog must be dropped together or kept together")
          .isEqualTo(otherHistoryEntries > 0);

      // and: applying the other changelog again does not fail on tables that already exist
      applyOtherChangelog(durableDataSource);
    } finally {
      dropOtherChangelog(durableDataSource);
    }
  }

  protected boolean tableExistsIn(DataSource dataSource, String tableName) throws SQLException {
    try (Connection conn = dataSource.getConnection()) {
      return tableExists(conn, tableName);
    }
  }

  protected void applyOtherChangelog(DataSource dataSource) throws Exception {
    applyChangelog(dataSource, "classpath:" + OTHER_CHANGELOG_PATH, "", SHARED_CHANGELOG_TABLE,
        SHARED_CHANGELOG_TABLE + "LOCK");
  }

  protected void dropOtherChangelog(DataSource dataSource) throws SQLException {
    try (Connection conn = dataSource.getConnection();
        Statement stmt = conn.createStatement()) {
      if (tableExists(conn, OTHER_CHANGELOG_TABLE)) {
        stmt.execute("DROP TABLE " + OTHER_CHANGELOG_TABLE);
      }
      deleteChangelogEntries(conn, OTHER_CHANGELOG_PATH);
    }
  }

  protected void deleteChangelogEntries(Connection conn, String pathFragment) throws SQLException {
    if (!tableExists(conn, SHARED_CHANGELOG_TABLE)) {
      return;
    }
    try (PreparedStatement stmt = conn.prepareStatement(
        "DELETE FROM " + SHARED_CHANGELOG_TABLE + " WHERE FILENAME LIKE ?")) {
      stmt.setString(1, "%" + pathFragment + "%");
      stmt.executeUpdate();
    }
  }

  /**
   * Returns the non-primary-key indices of the given table, mapping the upper-cased index name to its
   * upper-cased columns in index order.
   */
  protected Map<String, List<String>> getIndexColumns(DataSource dataSource, String tableName) throws SQLException {
    try (Connection conn = dataSource.getConnection()) {
      DatabaseMetaData meta = conn.getMetaData();
      for (String tableVariation : getNameVariations(tableName)) {
        Map<String, TreeMap<Short, String>> indices = new HashMap<>();
        try (ResultSet rs = meta.getIndexInfo(conn.getCatalog(), null, tableVariation, false, false)) {
          while (rs.next()) {
            String indexName = rs.getString("INDEX_NAME");
            String columnName = rs.getString("COLUMN_NAME");
            if (indexName != null && columnName != null) {
              indices.computeIfAbsent(indexName.toUpperCase(), k -> new TreeMap<>())
                  .put(rs.getShort("ORDINAL_POSITION"), columnName.toUpperCase());
            }
          }
        }
        if (!indices.isEmpty()) {
          Map<String, List<String>> result = new HashMap<>();
          indices.forEach((name, columns) -> result.put(name, List.copyOf(columns.values())));
          return result;
        }
      }
      return Map.of();
    }
  }

  /**
   * Applies the given Liquibase changelog under the {@link #PREFIX} table prefix, tracking changes in
   * prefixed history tables. This keeps the test away from the tables and the history that Spring
   * contexts of other tests share in the same database.
   *
   * @param dataSource the data source to apply the changelog to
   * @param changeLog the classpath location of the Liquibase changelog file
   * @throws Exception if an error occurs while applying the changelog
   */
  protected void applyChangelog(DataSource dataSource, String changeLog) throws Exception {
    applyChangelog(dataSource, changeLog, PREFIX, PREFIXED_CHANGELOG_TABLE, PREFIXED_CHANGELOG_LOCK_TABLE);
  }

  protected void applyChangelog(DataSource dataSource, String changeLog, String prefix, String historyTable,
      String historyLockTable) throws Exception {
    SpringLiquibase liquibase = new SpringLiquibase();
    liquibase.setResourceLoader(new DefaultResourceLoader());
    liquibase.setDataSource(dataSource);
    liquibase.setChangeLog(changeLog);
    liquibase.setChangeLogParameters(Map.of("prefix", prefix));
    liquibase.setDatabaseChangeLogTable(historyTable);
    liquibase.setDatabaseChangeLogLockTable(historyLockTable);
    liquibase.afterPropertiesSet();
  }

  /**
   * Inserts a row into the 0.1.0-era MIGRATION_MAPPING table using BIGINT for the C8_KEY column.
   *
   * @param dataSource the data source to insert the row into
   * @param c7Id the Camunda 7 ID
   * @param c8Key the Camunda 8 key as a Long (may be null)
   * @param type the migration mapping type
   * @throws SQLException if a database access error occurs
   */
  protected void insertRowWithBigIntKey(DataSource dataSource, String c7Id, Long c8Key, String type)
      throws SQLException {
    String sql = "INSERT INTO " + MIGRATION_MAPPING_TABLE + " (C7_ID, C8_KEY, TYPE, CREATE_TIME) VALUES (?, ?, ?, ?)";
    try (Connection conn = dataSource.getConnection();
        PreparedStatement stmt = conn.prepareStatement(sql)) {
      stmt.setString(1, c7Id);
      if (c8Key != null) {
        stmt.setLong(2, c8Key);
      } else {
        stmt.setNull(2, Types.BIGINT);
      }
      stmt.setString(3, type);
      stmt.setTimestamp(4, new java.sql.Timestamp(System.currentTimeMillis()));
      stmt.executeUpdate();
    }
  }

  /**
   * Returns the JDBC type code of the given column in the given table.
   * Handles different database naming conventions for metadata queries.
   *
   * @param dataSource the data source to query
   * @param tableName the name of the table
   * @param columnName the name of the column
   * @return the JDBC type code as defined in {@link java.sql.Types}
   * @throws SQLException if a database access error occurs
   * @throws RuntimeException if the column is not found in the table
   */
  protected int getColumnJdbcType(DataSource dataSource, String tableName, String columnName)
      throws SQLException {
    try (Connection conn = dataSource.getConnection()) {
      DatabaseMetaData meta = conn.getMetaData();

      // Try different case variations based on database type
      Set<String> tableNameVariations = getNameVariations(tableName);
      Set<String> columnNameVariations = getNameVariations(columnName);

      for (String tableVariation : tableNameVariations) {
        for (String columnVariation : columnNameVariations) {
          try (ResultSet rs = meta.getColumns(null, null, tableVariation, columnVariation)) {
            if (rs.next()) {
              return rs.getInt("DATA_TYPE");
            }
          }
        }
      }

      throw new RuntimeException("Column " + columnName + " not found in table " + tableName);
    }
  }

  protected int getColumnSize(DataSource dataSource, String tableName, String columnName) throws SQLException {
    try (Connection conn = dataSource.getConnection()) {
      DatabaseMetaData meta = conn.getMetaData();
      for (String tableVariation : getNameVariations(tableName)) {
        for (String columnVariation : getNameVariations(columnName)) {
          try (ResultSet rs = meta.getColumns(null, null, tableVariation, columnVariation)) {
            if (rs.next()) {
              return rs.getInt("COLUMN_SIZE");
            }
          }
        }
      }

      throw new RuntimeException("Column " + columnName + " not found in table " + tableName);
    }
  }

  protected void insertRowWithSkipReason(DataSource dataSource, String c7Id, String type, String skipReason)
      throws SQLException {
    String sql = "INSERT INTO " + MIGRATION_MAPPING_TABLE + " (C7_ID, TYPE, CREATE_TIME, SKIP_REASON) VALUES (?, ?, ?, ?)";
    try (Connection conn = dataSource.getConnection();
        PreparedStatement stmt = conn.prepareStatement(sql)) {
      stmt.setString(1, c7Id);
      stmt.setString(2, type);
      stmt.setTimestamp(3, new java.sql.Timestamp(System.currentTimeMillis()));
      stmt.setString(4, skipReason);
      stmt.executeUpdate();
    }
  }

  protected String findSkipReason(DataSource dataSource, String c7Id, String type) throws SQLException {
    String sql = "SELECT SKIP_REASON FROM " + MIGRATION_MAPPING_TABLE + " WHERE C7_ID = ? AND TYPE = ?";
    try (Connection conn = dataSource.getConnection();
        PreparedStatement stmt = conn.prepareStatement(sql)) {
      stmt.setString(1, c7Id);
      stmt.setString(2, type);
      try (ResultSet rs = stmt.executeQuery()) {
        return rs.next() ? rs.getString(1) : null;
      }
    }
  }

  /**
   * Returns name variations (original, uppercase, lowercase) to handle different database metadata conventions.
   *
   * <p>Different databases store metadata differently - some use uppercase (e.g., Oracle, H2),
   * some use lowercase (e.g., PostgreSQL), and some preserve the original case.
   *
   * @param name the original name
   * @return a set containing the unique case variations of the name
   */
  protected Set<String> getNameVariations(String name) {
    Set<String> variations = new LinkedHashSet<>();
    variations.add(name);
    variations.add(name.toUpperCase());
    variations.add(name.toLowerCase());
    return variations;
  }

  /**
   * Returns true if a row exists with the given C7 ID, C8 key (as VARCHAR), and type.
   *
   * @param dataSource the data source to query
   * @param c7Id the Camunda 7 ID to search for
   * @param c8Key the Camunda 8 key as a String to search for
   * @param type the migration mapping type to search for
   * @return true if a matching row exists, false otherwise
   * @throws SQLException if a database access error occurs
   */
  protected boolean rowExists(DataSource dataSource, String c7Id, String c8Key, String type)
      throws SQLException {
    String sql = "SELECT COUNT(*) FROM " + MIGRATION_MAPPING_TABLE + " WHERE C7_ID = ? AND C8_KEY = ? AND TYPE = ?";
    try (Connection conn = dataSource.getConnection();
        PreparedStatement stmt = conn.prepareStatement(sql)) {
      stmt.setString(1, c7Id);
      stmt.setString(2, c8Key);
      stmt.setString(3, type);
      try (ResultSet rs = stmt.executeQuery()) {
        return rs.next() && rs.getInt(1) > 0;
      }
    }
  }

  /**
   * Returns true if a row exists with the given C7 ID, a null C8 key, and the given type.
   *
   * @param dataSource the data source to query
   * @param c7Id the Camunda 7 ID to search for
   * @param type the migration mapping type to search for
   * @return true if a matching row with null C8 key exists, false otherwise
   * @throws SQLException if a database access error occurs
   */
  protected boolean rowExistsWithNullKey(DataSource dataSource, String c7Id, String type)
      throws SQLException {
    String sql = "SELECT COUNT(*) FROM " + MIGRATION_MAPPING_TABLE + " WHERE C7_ID = ? AND C8_KEY IS NULL AND TYPE = ?";
    try (Connection conn = dataSource.getConnection();
        PreparedStatement stmt = conn.prepareStatement(sql)) {
      stmt.setString(1, c7Id);
      stmt.setString(2, type);
      try (ResultSet rs = stmt.executeQuery()) {
        return rs.next() && rs.getInt(1) > 0;
      }
    }
  }

  /**
   * Creates a durable HikariCP data source using the configured database settings.
   *
   * <p>The database configuration must be initialized by calling {@link #setupDatabase()} before
   * calling this method.
   *
   * @return a configured HikariDataSource instance
   * @throws NullPointerException if setupDatabase() has not been called
   */
  protected HikariDataSource createDurableDataSource() {
    HikariDataSource ds = new HikariDataSource();
    ds.setJdbcUrl(dbConfig.jdbcUrl);
    ds.setUsername(dbConfig.username);
    ds.setPassword(dbConfig.password);
    ds.setDriverClassName(dbConfig.driverClassName);
    ds.setAutoCommit(true);
    ds.setMaximumPoolSize(2);
    ds.setMinimumIdle(0);
    return ds;
  }

  /**
   * Simple data class to hold database configuration.
   *
   * <p>This class stores the JDBC connection parameters needed to create a datasource
   * for the configured database type.
   */
  protected static class DatabaseConfig {
    final String jdbcUrl;
    final String username;
    final String password;
    final String driverClassName;

    DatabaseConfig(String jdbcUrl, String username, String password, String driverClassName) {
      this.jdbcUrl = jdbcUrl;
      this.username = username;
      this.password = password;
      this.driverClassName = driverClassName;
    }
  }


  /**
   * Creates a PostgreSQL database configuration.
   *
   * @param jdbcUrl the JDBC URL for the PostgreSQL instance
   * @return the database configuration
   */
  protected static DatabaseConfig createPostgreSqlConfig(String jdbcUrl) {
    return new DatabaseConfig(
        jdbcUrl,
        "camunda",
        "camunda",
        "org.postgresql.Driver"
    );
  }

  /**
   * Creates an Oracle database configuration.
   *
   * @param jdbcUrl the JDBC URL for the Oracle instance
   * @return the database configuration
   */
  protected static DatabaseConfig createOracleConfig(String jdbcUrl) {
    return new DatabaseConfig(
        jdbcUrl,
        "camunda",
        "camunda",
        "oracle.jdbc.OracleDriver"
    );
  }

  /**
   * Creates a MySQL database configuration.
   *
   * @param jdbcUrl the JDBC URL for the MySQL instance
   * @return the database configuration
   */
  protected static DatabaseConfig createMySqlConfig(String jdbcUrl) {
    return new DatabaseConfig(
        jdbcUrl,
        "camunda",
        "camunda",
        "com.mysql.cj.jdbc.Driver"
    );
  }

  /**
   * Creates a MariaDB database configuration.
   *
   * @param jdbcUrl the JDBC URL for the MariaDB instance
   * @return the database configuration
   */
  protected static DatabaseConfig createMariaDbConfig(String jdbcUrl) {
    return new DatabaseConfig(
        jdbcUrl,
        "camunda",
        "camunda",
        "org.mariadb.jdbc.Driver"
    );
  }

  /**
   * Creates a SQL Server database configuration.
   *
   * @param jdbcUrl the JDBC URL for the SQL Server instance
   * @return the database configuration
   */
  protected static DatabaseConfig createSqlServerConfig(String jdbcUrl) {
    return new DatabaseConfig(
        jdbcUrl,
        "sa",
        "Camunda123!",
        "com.microsoft.sqlserver.jdbc.SQLServerDriver"
    );
  }

  /**
   * Creates an H2 database configuration with a unique in-memory database.
   *
   * @return the database configuration
   */
  protected static DatabaseConfig createH2Config() {
    return new DatabaseConfig(
        "jdbc:h2:mem:upgrade-test-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;DB_CLOSE_ON_EXIT=FALSE",
        "sa",
        "sa",
        "org.h2.Driver"
    );
  }

  /**
   * Cleans up the tables this test created in a database-agnostic way.
   *
   * <p>Only the prefixed migrator table and the prefixed Liquibase history tables are dropped. The
   * shared DATABASECHANGELOG table and the tables of other changelogs (such as the Camunda 8 RDBMS
   * schema created by other Spring contexts of the same test run) are not touched: dropping the shared
   * history without its tables makes the next context re-run those changelogs against tables that
   * already exist.
   *
   * @param dataSource the data source to clean up
   * @throws SQLException if a database access error occurs
   */
  protected void cleanupDatabase(DataSource dataSource) throws SQLException {
    try (Connection conn = dataSource.getConnection();
        Statement stmt = conn.createStatement()) {

      if (activeProfile.equals("h2")) {
        // The in-memory database is private to this test, so everything can go
        stmt.execute("DROP ALL OBJECTS");
        return;
      }
      for (String table : List.of(MIGRATION_MAPPING_TABLE, PREFIXED_CHANGELOG_TABLE, PREFIXED_CHANGELOG_LOCK_TABLE)) {
        dropTableIfExists(stmt, table);
      }
    }
  }

  /**
   * Drops the given table if it exists, using the syntax of the active database.
   *
   * @param stmt the SQL statement to use
   * @param tableName the name of the table to drop
   * @throws SQLException if a database access error occurs
   */
  protected void dropTableIfExists(Statement stmt, String tableName) throws SQLException {
    switch (activeProfile) {
    case "postgresql":
    case "postgresql-15":
      stmt.execute("DROP TABLE IF EXISTS " + tableName + " CASCADE");
      break;
    case "oracle":
    case "oracle-19":
      try {
        stmt.execute("DROP TABLE " + tableName + " CASCADE CONSTRAINTS");
      } catch (SQLException e) {
        // Table doesn't exist, which is fine
      }
      break;
    case "sqlserver":
      stmt.execute("IF OBJECT_ID('" + tableName + "', 'U') IS NOT NULL DROP TABLE " + tableName);
      break;
    default: // mysql, mariadb
      stmt.execute("DROP TABLE IF EXISTS " + tableName);
    }
  }

  protected boolean tableExists(Connection conn, String tableName) throws SQLException {
    DatabaseMetaData meta = conn.getMetaData();
    for (String variation : getNameVariations(tableName)) {
      try (ResultSet rs = meta.getTables(conn.getCatalog(), null, variation, new String[] {"TABLE"})) {
        if (rs.next()) {
          return true;
        }
      }
    }
    return false;
  }

  protected int countChangelogEntries(DataSource dataSource, String pathFragment) throws SQLException {
    try (Connection conn = dataSource.getConnection()) {
      if (!tableExists(conn, SHARED_CHANGELOG_TABLE)) {
        return 0;
      }
      try (PreparedStatement stmt = conn.prepareStatement(
          "SELECT COUNT(*) FROM " + SHARED_CHANGELOG_TABLE + " WHERE FILENAME LIKE ?")) {
        stmt.setString(1, "%" + pathFragment + "%");
        try (ResultSet rs = stmt.executeQuery()) {
          return rs.next() ? rs.getInt(1) : 0;
        }
      }
    }
  }

  /**
   * Closes and cleans up the given datasource.
   * Silently handles cleanup errors without failing the test.
   *
   * @param dataSource the datasource to close and clean up
   */
  protected void closeAndCleanupDataSource(HikariDataSource dataSource) {
    if (dataSource != null && !dataSource.isClosed()) {
      try (dataSource) {
        cleanupDatabase(dataSource);
      } catch (Exception e) {
        // Log but don't fail on cleanup errors
        System.err.println("Error during database cleanup: " + e.getMessage());
      }
    }
  }

}
