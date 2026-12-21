/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl.logging;

import static io.camunda.migration.data.constants.MigratorConstants.DEFAULT_LEGACY_ID_PREFIX;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Centralized logging utility for Configuration class.
 * Contains all log messages and string constants used in configuration.
 */
public class ConfigurationLogs {

  protected static final Logger LOGGER = LoggerFactory.getLogger(ConfigurationLogs.class);

  // Error Messages
  public static final String ERROR_CLASS_NAME_NULL_OR_EMPTY = "Interceptor class name cannot be null or empty";
  public static final String ERROR_CLASS_NOT_IMPLEMENT_INTERFACE = "Class %s does not implement %s interface";
  public static final String ERROR_FAILED_TO_REGISTER = "Failed to register interceptor: ";
  public static final String ERROR_PARSING_CONFIGURATION = "An exception occurred while parsing interceptor configuration.";
  public static final String C8_SCHEMA_PROPERTY_ERROR = "Could not determine property for C8 database schema creation.";
  public static final String JDBC_DRIVER_CLASS_NOT_FOUND_ERROR = "Configured JDBC driver [{}] was not found on the classpath. Please make sure that the JDBC driver jar is in the configuration/userlib/ directory.";
  public static final String INVALID_IDENTITY_PROPERTIES_ERROR = "Invalid property combination: camunda.migrator.identity.skip-groups=true requires camunda.migrator.identity.skip-users=true. Either set skip-users to true or set skip-groups to false.";
  public static final String LEGACY_ID_PREFIX_BLANK_ERROR = "Invalid property camunda.migrator.history.legacy-id-prefix: the prefix must not be blank. Remove the property to use the default '%s', or configure a non-blank value.";
  public static final String LEGACY_ID_PREFIX_TOO_LONG_ERROR = "Invalid property camunda.migrator.history.legacy-id-prefix '%s': the prefix must not exceed %d characters.";
  public static final String LEGACY_ID_PREFIX_INVALID_CHARS_ERROR = "Invalid property camunda.migrator.history.legacy-id-prefix '%s': the prefix must start with a letter or underscore and may only contain letters, digits, '.', '-' and '_'.";

  // Info Messages
  public static final String INFO_CONFIGURING_INTERCEPTORS = "Configuring {} interceptors";
  public static final String INFO_TOTAL_INTERCEPTORS_CONFIGURED = "In total {} {} interceptors configured";
  public static final String INFO_SUCCESSFULLY_REGISTERED = "Successfully registered interceptor: {}";
  public static final String INFO_LIQUIBASE_CREATING_TABLE_SCHEMA = "Creating table schema with Liquibase change log file '{}' with table prefix '{}'.";
  public static final String INFO_LEGACY_ID_PREFIX = "Using Camunda 7 legacy definition ID prefix '{}' for history migration.";

  // Debug Messages
  public static final String DEBUG_NO_INTERCEPTORS = "No interceptors configured in configuration file";
  public static final String DEBUG_CREATING_INSTANCE = "Creating {} instance for class: {}";
  public static final String DEBUG_SETTING_PROPERTIES = "Setting properties for {} interceptor: {}";

  public static final String ENTITY = "entity";
  public static final String VARIABLE = "variable";

  /**
   * Logs the start of interceptor configuration process.
   */
  public static void logConfiguringInterceptors(String type) {
    LOGGER.info(INFO_CONFIGURING_INTERCEPTORS, type);
  }

  /**
   * Logs the total number of configured interceptors.
   *
   * @param count the number of configured interceptors
   */
  public static void logTotalInterceptorsConfigured(int count, String type) {
    LOGGER.info(INFO_TOTAL_INTERCEPTORS_CONFIGURED, count, type);
  }

  /**
   * Logs when no interceptors are configured in config file.
   */
  public static void logNoInterceptorsConfigured() {
    LOGGER.debug(DEBUG_NO_INTERCEPTORS);
  }

  /**
   * Logs successful registration of an interceptor.
   *
   * @param className the class name of the registered interceptor
   */
  public static void logSuccessfullyRegistered(String className) {
    LOGGER.info(INFO_SUCCESSFULLY_REGISTERED, className);
  }

  /**
   * Logs failure to register an interceptor.
   *
   * @param className the class name of the failed interceptor
   * @param exception the exception that occurred
   */
  public static void logFailedToRegister(String className, Exception exception) {
    LOGGER.error(ERROR_FAILED_TO_REGISTER + className, exception);
  }

  /**
   * Logs the creation of an interceptor instance.
   *
   * @param type      the type of the interceptor being created
   * @param className the class name of the interceptor being created
   */
  public static void logCreatingInstance(String type, String className) {
    LOGGER.debug(DEBUG_CREATING_INSTANCE, type, className);
  }

  /**
   * Logs when setting properties for an interceptor.
   *
   * @param type      the type of the interceptor being created
   * @param className the class name of the interceptor
   */
  public static void logSettingProperties(String type, String className) {
    LOGGER.debug(DEBUG_SETTING_PROPERTIES, type, className);
  }

  /**
   * Logs when any interceptor is disabled via configuration.
   *
   * @param className the class name of the disabled interceptor
   */
  public static void logInterceptorDisabled(String className) {
    LOGGER.info("Interceptor disabled via configuration: {}", className);
  }

  /**
   * Logs when an interceptor is already loaded and doesn't need to be created again.
   *
   * @param className the class name of the interceptor already loaded
   */
  public static void logInterceptorAlreadyLoaded(String className) {
    LOGGER.debug("Interceptor already loaded: {}", className);
  }

  /**
   * Logs when an interceptor specified for disabling was not found in the context.
   *
   * @param className the class name of the interceptor not found
   */
  public static void logInterceptorNotFoundForDisabling(String type, String className) {
    LOGGER.warn("Interceptor specified for disabling not found in {}s: {}", type, className);
  }

  /**
   * Logs when creating table schema properties for an interceptor.
   *
   * @param changeLogFile the changeLog file used for Liquibase
   * @param tablePrefix   the prefix for the tables
   */
  public static void logCreatingTableSchema(String changeLogFile, String tablePrefix) {
    LOGGER.info(INFO_LIQUIBASE_CREATING_TABLE_SCHEMA, changeLogFile, tablePrefix);
  }

  /**
   * Gets the error message for null or empty class name.
   *
   * @return the error message
   */
  public static String getClassNameNullOrEmptyError() {
    return ERROR_CLASS_NAME_NULL_OR_EMPTY;
  }

  /**
   * Gets the error message for class not implementing interface.
   *
   * @param className the class name
   * @return the formatted error message
   */
  public static String getClassNotImplementInterfaceError(String className, String type) {
    return String.format(ERROR_CLASS_NOT_IMPLEMENT_INTERFACE, className, type);
  }

  /**
   * Gets the error message for failed registration.
   *
   * @param className the class name
   * @return the formatted error message
   */
  public static String getFailedToRegisterError(String className) {
    return ERROR_FAILED_TO_REGISTER + className;
  }

  /**
   * Gets the error message for parsing configuration.
   *
   * @return the error message
   */
  public static String getParsingConfigurationError() {
    return ERROR_PARSING_CONFIGURATION;
  }

  /**
   * Gets the error message for C8 RDBMS user char column size.
   *
   * @return the error message
   */
  public static String getC8SchemaPropertyError() {
    return C8_SCHEMA_PROPERTY_ERROR;
  }

  /**
   * Logs when the configured JDBC driver class is not found on the classpath.
   */
  public static void logInvalidJdbcDriver(String driverClassName) {
    LOGGER.error(JDBC_DRIVER_CLASS_NOT_FOUND_ERROR, driverClassName);
  }

  public static void logInvalidIdentityPropertyCombination() {
    LOGGER.error(INVALID_IDENTITY_PROPERTIES_ERROR);
  }

  /**
   * Logs the effective prefix applied to migrated Camunda 7 historical definition IDs.
   *
   * @param prefix the effective legacy ID prefix
   */
  public static void logEffectiveLegacyIdPrefix(String prefix) {
    LOGGER.info(INFO_LEGACY_ID_PREFIX, prefix);
  }

  /**
   * @return the error message for a blank legacy ID prefix.
   */
  public static String getLegacyIdPrefixBlankError() {
    return String.format(LEGACY_ID_PREFIX_BLANK_ERROR, DEFAULT_LEGACY_ID_PREFIX);
  }

  /**
   * @param prefix    the invalid prefix
   * @param maxLength the maximum allowed length
   * @return the error message for a legacy ID prefix that exceeds the maximum length.
   */
  public static String getLegacyIdPrefixTooLongError(String prefix, int maxLength) {
    return String.format(LEGACY_ID_PREFIX_TOO_LONG_ERROR, prefix, maxLength);
  }

  /**
   * @param prefix the invalid prefix
   * @return the error message for a legacy ID prefix containing disallowed characters.
   */
  public static String getLegacyIdPrefixInvalidCharsError(String prefix) {
    return String.format(LEGACY_ID_PREFIX_INVALID_CHARS_ERROR, prefix);
  }

}
