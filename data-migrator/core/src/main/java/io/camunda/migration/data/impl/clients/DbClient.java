/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.data.impl.clients;

import static io.camunda.migration.data.impl.logging.DbClientLogs.FAILED_TO_CHECK_EXISTENCE;
import static io.camunda.migration.data.impl.logging.DbClientLogs.FAILED_TO_CHECK_KEY;
import static io.camunda.migration.data.impl.logging.DbClientLogs.FAILED_TO_DELETE;
import static io.camunda.migration.data.impl.logging.DbClientLogs.FAILED_TO_FIND_ALL;
import static io.camunda.migration.data.impl.logging.DbClientLogs.FAILED_TO_FIND_KEY_BY_ID;
import static io.camunda.migration.data.impl.logging.DbClientLogs.FAILED_TO_FIND_LATEST_C7_ID;
import static io.camunda.migration.data.impl.logging.DbClientLogs.FAILED_TO_FIND_LATEST_CREATE_TIME;
import static io.camunda.migration.data.impl.logging.DbClientLogs.FAILED_TO_FIND_MIGRATED_COUNT;
import static io.camunda.migration.data.impl.logging.DbClientLogs.FAILED_TO_FIND_PARTITION_ID_BY_C7_ID;
import static io.camunda.migration.data.impl.logging.DbClientLogs.FAILED_TO_FIND_SKIPPED_COUNT;
import static io.camunda.migration.data.impl.logging.DbClientLogs.FAILED_TO_INSERT_RECORD;
import static io.camunda.migration.data.impl.logging.DbClientLogs.FAILED_TO_UPDATE_KEY;
import static io.camunda.migration.data.impl.logging.DbClientLogs.FAILED_TO_UPDATE_SKIP_REASON;
import static io.camunda.migration.data.impl.persistence.IdKeyMapper.TYPE;
import static io.camunda.migration.data.impl.util.ExceptionUtils.callApi;

import io.camunda.migration.data.config.property.MigratorProperties;
import io.camunda.migration.data.impl.Pagination;
import io.camunda.migration.data.impl.history.EntitySkippedException;
import io.camunda.migration.data.impl.logging.DbClientLogs;
import io.camunda.migration.data.impl.persistence.IdKeyDbModel;
import io.camunda.migration.data.impl.persistence.IdKeyMapper;
import io.camunda.migration.data.impl.util.PrintUtils;
import io.camunda.migration.data.impl.util.SkipReasons;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Wrapper class for IdKeyMapper database operations with exception handling.
 * Maintains the same exception wrapping behavior as ExceptionUtils.callApi.
 */
@Component
public class DbClient {

  /**
   * Size of the {@code SKIP_REASON} column of the migration mapping table.
   */
  public static final int SKIP_REASON_MAX_BYTES = 4000;

  @Autowired
  protected MigratorProperties properties;

  @Autowired
  protected IdKeyMapper idKeyMapper;

  /**
   * Checks if an entity exists in the mapping table by type and id.
   */
  public boolean checkExistsByC7IdAndType(String c7Id, TYPE type) {
    return callApi(() -> idKeyMapper.checkExistsByC7IdAndType(type, c7Id), FAILED_TO_CHECK_EXISTENCE + c7Id);
  }

  /**
   * Checks if an entity exists in the mapping table by type and id.
   */
  public boolean checkHasC8KeyByC7IdAndType(String c7Id, TYPE type) {
    return callApi(() -> idKeyMapper.checkHasC8KeyByC7IdAndType(type, c7Id), FAILED_TO_CHECK_KEY + c7Id);
  }

  /**
   * Finds the latest create time by type.
   */
  public Date findLatestCreateTimeByType(TYPE type) {
    Date latestCreateTime = callApi(() -> idKeyMapper.findLatestCreateTimeByType(type),
        FAILED_TO_FIND_LATEST_CREATE_TIME + type);
    DbClientLogs.foundLatestCreateTime(latestCreateTime, type);
    return latestCreateTime;
  }

  /**
   * Finds the most recently migrated ID for the given type.
   */
  public String findLatestIdByType(TYPE type) {
    String c7Id = callApi(() -> idKeyMapper.findLatestIdByType(type), FAILED_TO_FIND_LATEST_C7_ID + type);
    DbClientLogs.foundLatestIdForType(c7Id, type);
    return c7Id;
  }

  /**
   * Finds the key by C7 ID and type.
   */
  public Long findC8KeyByC7IdAndType(String c7Id, TYPE type) {
    return callApi(() -> idKeyMapper.findC8KeyByC7IdAndType(c7Id, type), FAILED_TO_FIND_KEY_BY_ID + c7Id);
  }

  /**
   * Finds the partition ID stored for the given C7 ID and type.
   *
   * <p>Returns {@code null} if no record exists or if the record has no partition ID set.
   */
  public Integer findPartitionIdByC7IdAndType(String c7Id, TYPE type) {
    return callApi(() -> idKeyMapper.findPartitionIdByC7IdAndType(c7Id, type), FAILED_TO_FIND_PARTITION_ID_BY_C7_ID + c7Id);
  }

  /**
   * Finds all C7 IDs.
   */
  public List<String> findAllC7Ids() {
    return callApi(() -> idKeyMapper.findAllC7Ids(), FAILED_TO_FIND_ALL);
  }

  /**
   * Updates a record by setting the key for an existing ID and type.
   */
  public void updateC8KeyByC7IdAndType(String c7Id, Long c8Key, TYPE type) {
    updateC8KeyByC7IdAndType(c7Id, (c8Key == null) ? null : c8Key.toString(), type, null);
  }

  /**
   * Updates a record by setting the key and partition ID for an existing ID and type.
   */
  public void updateC8KeyByC7IdAndType(String c7Id, String c8Key, TYPE type, Integer partitionId) {
    DbClientLogs.updatingC8KeyForC7Id(c7Id, c8Key);
    var model = createIdKeyDbModel(c7Id, c8Key, type);
    model.setPartitionId(partitionId);
    callApi(() -> idKeyMapper.updateAndClearSkipReason(model), FAILED_TO_UPDATE_KEY + c8Key);
  }

  public void updateSkipReason(String c7Id, TYPE type, String skipReason) {
    if (!properties.getSaveSkipReason()) {
      return;
    }

    DbClientLogs.updatingSkipReason(c7Id, skipReason);
    var model = createIdKeyDbModel(c7Id, null, null, type, truncateSkipReason(skipReason));
    callApi(() -> idKeyMapper.updateSkipReason(model), FAILED_TO_UPDATE_SKIP_REASON + c7Id);
  }

  /**
   * Inserts a new record of the given type into the mapping table.
   */
  public void insert(String c7Id, Long c8Key, Date createTime, TYPE type) {
    insert(c7Id, (c8Key == null) ? null : c8Key.toString(), createTime, type, null, null);
  }

  /**
   * Inserts a new record into the mapping table.
   */
  public void insert(String c7Id, Long c8Key, TYPE type) {
    insert(c7Id, (c8Key == null) ? null : c8Key.toString(), null, type, null, null);
  }

  /**
   * Inserts a new record of the given type into the mapping table.
   */
  public void insert(String c7Id, Long c8Key, Date createTime, TYPE type, String skipReason) {
    insert(c7Id, (c8Key == null) ? null : c8Key.toString(), createTime, type, skipReason, null);
  }

  /**
   * Inserts a new record of the given type into the mapping table with a partition ID.
   */
  public void insert(String c7Id, String c8Key, Date createTime, TYPE type, Integer partitionId) {
    insert(c7Id, c8Key, createTime, type, null, partitionId);
  }

  /**
   * Inserts a new record of the given type into the mapping table.
   */
  public void insert(String c7Id, String c8Key, Date createTime, TYPE type, String skipReason) {
    insert(c7Id, c8Key, createTime, type, skipReason, null);
  }

  /**
   * Inserts a new record of the given type into the mapping table.
   */
  public void insert(String c7Id, String c8Key, Date createTime, TYPE type, String skipReason, Integer partitionId) {
    String finalSkipReason = properties.getSaveSkipReason() ? truncateSkipReason(skipReason) : null;
    DbClientLogs.insertingRecord(c7Id, createTime, null, finalSkipReason);
    var model = createIdKeyDbModel(c7Id, createTime, c8Key, type, finalSkipReason, partitionId);
    callApi(() -> idKeyMapper.insert(model), FAILED_TO_INSERT_RECORD + c7Id);
  }

  /**
   * All skip reasons of an entity are stored together, so they are truncated to fit the column.
   */
  protected String truncateSkipReason(String skipReason) {
    return SkipReasons.truncate(skipReason, SKIP_REASON_MAX_BYTES);
  }

  /**
   * Lists migrated entity mappings (C7 ID -> C8 Key) by type with pagination and prints them.
   */
  public void listMigratedMappingsByType(TYPE type) {
    new Pagination<IdKeyDbModel>().pageSize(properties.getPageSize())
        .maxCount(() -> idKeyMapper.countMigratedByType(type))
        .page(offset -> idKeyMapper.findMigratedByType(type, offset, properties.getPageSize()))
        .callback(mapping -> PrintUtils.printMapping(mapping.getC7Id(), mapping.getC8Key()));
  }

  /**
   * Lists migrated C7 IDs by type with pagination and prints them (without C8 keys).
   */
  public void listMigratedC7IdsByType(TYPE type) {
    new Pagination<IdKeyDbModel>().pageSize(properties.getPageSize())
        .maxCount(() -> idKeyMapper.countMigratedByType(type))
        .page(offset -> idKeyMapper.findMigratedByType(type, offset, properties.getPageSize()))
        .callback(mapping -> PrintUtils.print(mapping.getC7Id()));
  }

  /**
   * Lists skipped entities by type with pagination and prints them.
   */
  public void listSkippedEntitiesByType(TYPE type) {
    new Pagination<String>().pageSize(properties.getPageSize())
        .maxCount(() -> idKeyMapper.countSkippedByType(type))
        .page(offset -> idKeyMapper.findSkippedByTypeWithOffset(type, offset, properties.getPageSize())
            .stream()
            .map(IdKeyDbModel::getC7Id)
            .collect(Collectors.toList()))
        .callback(PrintUtils::print);
  }

  /**
   * Processes skipped entities of the given type with pagination.
   * Performs a single pass through all skipped entities.
   *
   * <p>Uses cursor-based pagination with lastId to reliably iterate through all
   * skipped entities, even when some are migrated (removed from skipped list) during processing.
   *
   * @param type the entity type to process
   * @param callback function that processes a skipped entity and returns {@code null} if it was
   *     successfully migrated, or an {@link EntitySkippedException} if the entity remains skipped
   * @return a list of {@link EntitySkippedException}s for all entities that could not be migrated
   */
  public List<EntitySkippedException> fetchAndHandleSkippedForType(TYPE type, Function<IdKeyDbModel, EntitySkippedException> callback) {
    int pageSize = properties.getPageSize();
    String lastId = null;
    List<EntitySkippedException> skippedExceptions = new ArrayList<>();

    List<IdKeyDbModel> fetched;
    do {
      fetched = idKeyMapper.findSkippedByTypeWithCursor(type, lastId, pageSize);

      for (IdKeyDbModel entity : fetched) {
        EntitySkippedException exception = callback.apply(entity);
          if (exception != null) {
            skippedExceptions.add(exception);
          }
        lastId = entity.getC7Id();
      }
    } while (!fetched.isEmpty());

    return skippedExceptions;
  }

  /**
   * Processes skipped entities with pagination using a Consumer callback.
   *
   * @param type the entity type to process
   * @param callback consumer that processes each entity
   */
  public void fetchAndHandleSkippedForType(TYPE type, Consumer<IdKeyDbModel> callback) {
    fetchAndHandleSkippedForType(type, entity -> {
      callback.accept(entity);
      return null;
    });
  }

  /**
   * Finds the count of skipped entities for all types
   */
  public Long countSkipped() {
    return callApi(() -> idKeyMapper.countSkipped(), FAILED_TO_FIND_SKIPPED_COUNT);
  }

  /**
   * Finds the count of migrated entities for the given type
   */
  public Long countMigratedByType(TYPE type) {
    return callApi(() -> idKeyMapper.countMigratedByType(type), FAILED_TO_FIND_MIGRATED_COUNT);
  }

  /**
   * Finds the count of skipped entities for the given type
   */
  public Long countSkippedByType(TYPE type) {
    return callApi(() -> idKeyMapper.countSkippedByType(type), FAILED_TO_FIND_SKIPPED_COUNT);
  }

  /**
   * Deletes all mappings from the database.
   */
  public void deleteAllMappings() {
    findAllC7Ids().forEach(this::deleteByC7Id);
  }

  /**
   * Deletes a mapping by C7 ID.
   */
  protected void deleteByC7Id(String c7Id) {
    callApi(() -> idKeyMapper.deleteByC7Id(c7Id), FAILED_TO_DELETE + c7Id);
  }

  /**
   * Creates a new IdKeyDbModel instance with the provided parameters including skip reason.
   */
  protected IdKeyDbModel createIdKeyDbModel(String c7Id, Date createTime, String c8Key, TYPE type, String skipReason) {
    return createIdKeyDbModel(c7Id, createTime, c8Key, type, skipReason, null);
  }

  /**
   * Creates a new IdKeyDbModel instance with the provided parameters including skip reason and partition ID.
   */
  protected IdKeyDbModel createIdKeyDbModel(String c7Id, Date createTime, String c8Key, TYPE type, String skipReason, Integer partitionId) {
    var keyIdDbModel = new IdKeyDbModel();
    keyIdDbModel.setC7Id(c7Id);
    keyIdDbModel.setCreateTime(createTime);
    keyIdDbModel.setC8Key(c8Key);
    keyIdDbModel.setType(type);
    keyIdDbModel.setSkipReason(skipReason);
    keyIdDbModel.setPartitionId(partitionId);
    return keyIdDbModel;
  }

  /**
   * Creates a new IdKeyDbModel instance with the provided parameters.
   */
  protected IdKeyDbModel createIdKeyDbModel(String c7Id, String c8Key, TYPE type) {
    return createIdKeyDbModel(c7Id, null, c8Key, type, null);
  }
}
