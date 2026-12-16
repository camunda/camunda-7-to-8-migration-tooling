/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
package io.camunda.migration.diagram.converter.cli;

import static io.camunda.migration.diagram.converter.cli.ConvertCommand.*;

import io.camunda.migration.diagram.converter.ConverterProperties;
import io.camunda.migration.diagram.converter.ConverterPropertiesFactory;
import io.camunda.migration.diagram.converter.DefaultConverterProperties;
import io.camunda.migration.diagram.converter.DiagramCheckResult;
import io.camunda.migration.diagram.converter.DiagramConverter;
import io.camunda.migration.diagram.converter.DiagramConverterFactory;
import io.camunda.migration.diagram.converter.DiagramType;
import io.camunda.migration.diagram.converter.FormConversionResult;
import io.camunda.migration.diagram.converter.FormConverter;
import io.camunda.migration.diagram.converter.excel.ExcelWriter;
import io.camunda.migration.diagram.converter.expression.ExpressionMappings;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.Callable;
import org.apache.commons.io.FilenameUtils;
import org.camunda.bpm.model.xml.ModelInstance;
import picocli.CommandLine.Option;

public abstract class AbstractConvertCommand implements Callable<Integer> {
  private static final String DEFAULT_PREFIX = "converted-c8-";

  protected final DiagramConverter converter;
  protected int returnCode = 0;

  @Option(
      names = {"-d", "--documentation"},
      description = "If enabled, messages are also appended to documentation")
  boolean documentation;

  @Option(
      names = "--only-task-and-warning",
      description =
          "If enabled, only WARNING and TASK messages are appended to BPMN element documentation. Implies --documentation")
  boolean onlyTaskAndWarning;

  @Option(
      names = {"--default-job-type"},
      description =
          "Job type used when adjusting delegates. If set, the default value from the 'converter-properties.properties' is overridden")
  String defaultJobType;

  @Option(
      names = {"--prefix"},
      description = "Prefix for the name of the generated file",
      defaultValue = DEFAULT_PREFIX)
  String prefix = DEFAULT_PREFIX;

  @Option(
      names = {"-o", "--override"},
      description = "If enabled, existing files are overridden")
  boolean override;

  @Option(
      names = {"--platform-version"},
      description = "Target platform version. Defaults to Camunda 8.10 (latest stable).")
  String platformVersion;

  @Option(
      names = {"--csv"},
      description =
          "If enabled, a CSV file will be created containing the results for the analysis")
  boolean csv;

  @Option(
      names = {"--json"},
      description =
          "If enabled, a JSON file will be created containing the results for the analysis")
  boolean json;

  @Option(
      names = {"--xlsx"},
      description =
          "If enabled, a XLSX file will be created containing the results for the analysis")
  boolean xlsx;

  @Option(
      names = {"--md", "--markdown"},
      description =
          "If enabled, a markdown file will be created containing the results for all conversions")
  boolean markdown;

  @Option(
      names = {"--expressions"},
      description =
          "If enabled, a JSON file will be created containing all expressions found in the diagrams, without duplicates. After review, it can be passed back with --expression-mappings")
  boolean expressions;

  @Option(
      names = {"--expression-mappings"},
      paramLabel = "<file>",
      description =
          "JSON file that maps Camunda 7 expressions to Camunda 8 expressions. Matching expressions are replaced with the mapped value instead of being transformed automatically")
  File expressionMappingsFile;

  @Option(names = "--check", description = "If enabled, no converted diagrams are exported")
  boolean check;

  @Option(
      names = "--disable-append-elements",
      description = "Disables adding conversion messages to the bpmn xml")
  boolean disableAppendElements;

  @Option(
      names = "--keep-job-type-blank",
      description =
          "Sets all job types to blank so that you need to edit those after conversion yourself")
  boolean keepJobTypeBlank;

  @Option(
      names = "--always-use-default-job-type",
      description =
          "Always fill in the configured default job type, interesting if you want to use one delegation job worker (like the Camunda 7 Adapter).")
  boolean alwaysUseDefaultJobType;

  @Option(
      names = "--add-data-migration-execution-listener",
      description =
          "Add an execution listener on blank start events that can be used for the Camunda 7 Data Migrator")
  boolean addDataMigrationExecutionListener;

  @Option(
      names = "--data-migration-execution-listener-job-type",
      description =
          "Name of the job type of the listener. If set, the default value from the 'converter-properties.properties' is overridden")
  String dataMigrationExecutionListenerJobType;

  public AbstractConvertCommand() {
    DiagramConverterFactory factory = DiagramConverterFactory.getInstance();
    factory.getNotificationServiceFactory().setInstance(new PrintNotificationServiceImpl());
    converter = factory.get();
  }

  @Override
  public final Integer call() {
    returnCode = 0;
    if (!readExpressionMappings()) {
      return returnCode;
    }
    Map<File, ModelInstance> modelInstances = modelInstances();
    List<File> formFileList = formFiles();
    Map<File, FormConversionResult> formResults = processFormFiles(formFileList);
    CheckedModels checkedModels = checkModels(modelInstances);
    List<DiagramCheckResult> results = new ArrayList<>(checkedModels.results());
    results.addAll(formResults.values().stream().map(FormConversionResult::checkResult).toList());
    writeResults(checkedModels.modelInstances(), results);
    writeConvertedFormFiles(formResults);
    return returnCode;
  }

  private Map<String, String> expressionMappings = Map.of();

  private boolean readExpressionMappings() {
    expressionMappings = Map.of();
    if (expressionMappingsFile == null) {
      return true;
    }
    try (Reader reader =
        Files.newBufferedReader(expressionMappingsFile.toPath(), StandardCharsets.UTF_8)) {
      expressionMappings = ExpressionMappings.read(reader);
      LOG_CLI.info(
          "Read {} expression mappings from {}",
          expressionMappings.size(),
          expressionMappingsFile.getAbsolutePath());
      return true;
    } catch (IOException | RuntimeException e) {
      LOG_CLI.error(
          "Error while reading expression mappings {}: {}",
          expressionMappingsFile.getAbsolutePath(),
          createMessage(e));
      returnCode = 1;
      return false;
    }
  }

  protected List<File> formFiles() {
    return List.of();
  }

  private Map<File, FormConversionResult> processFormFiles(List<File> formFileList) {
    if (formFileList.isEmpty()) {
      return Map.of();
    }
    ConverterProperties properties =
        ConverterPropertiesFactory.getInstance().merge(converterProperties());
    Map<File, FormConversionResult> results = new LinkedHashMap<>();
    for (File formFile : formFileList) {
      try {
        String content = Files.readString(formFile.toPath(), StandardCharsets.UTF_8);
        results.put(
            formFile,
            FormConverter.convertAndCheck(modelIdentifier(formFile), content, properties));
      } catch (IOException | RuntimeException e) {
        LOG_CLI.error(
            "Error while processing form file {}: {}",
            formFile.getAbsolutePath(),
            createMessage(e));
        returnCode = 1;
      }
    }
    return results;
  }

  private void writeConvertedFormFiles(Map<File, FormConversionResult> formResults) {
    if (check || formResults.isEmpty()) {
      return;
    }
    if (!createTargetDirectory()) {
      return;
    }
    for (Entry<File, FormConversionResult> formResult : formResults.entrySet()) {
      File formFile = formResult.getKey();
      File outFile = prefixFileName(formFile);
      if (!override && outFile.exists()) {
        LOG_CLI.error("File already exists: {}", outFile);
        returnCode = 1;
        continue;
      }
      try {
        // JSON is specified as UTF-8 (RFC 8259); pin the charset so an explicit
        // -Dfile.encoding override can't corrupt the converted form
        Files.writeString(
            outFile.toPath(), formResult.getValue().convertedForm(), StandardCharsets.UTF_8);
        LOG_CLI.info("Created {}", outFile);
      } catch (IOException | RuntimeException e) {
        LOG_CLI.error(
            "Error while converting form file {}: {}",
            formFile.getAbsolutePath(),
            createMessage(e));
        returnCode = 1;
      }
    }
  }

  private void writeResults(
      Map<File, ModelInstance> modelInstances, List<DiagramCheckResult> results) {
    if ((!check || csv || xlsx || markdown || json || expressions) && !createTargetDirectory()) {
      return;
    }
    if (!check) {
      for (Entry<File, ModelInstance> modelInstance : modelInstances.entrySet()) {
        File file = prefixFileName(modelInstance.getKey());
        if (!override && file.exists()) {
          LOG_CLI.error("File already exists: {}", file);
          returnCode = 1;
          continue;
        }
        file = determineFileName(file);
        try (FileWriter fw = new FileWriter(file)) {
          converter.printXml(modelInstance.getValue().getDocument(), true, fw);
          fw.flush();
          LOG_CLI.info("Created {}", file);
        } catch (IOException | RuntimeException e) {
          LOG_CLI.error("Error while creating diagram file: {}", createMessage(e));
          returnCode = 1;
        }
      }
    }
    if (csv) {
      File csvFile = determineFileName(new File(targetDirectory(), "analysis-results.csv"));
      try (FileWriter fw = new FileWriter(csvFile)) {
        converter.writeCsvFile(results, fw);
        LOG_CLI.info("Created {}", csvFile);
      } catch (IOException | RuntimeException e) {
        LOG_CLI.error("Error while creating csv results: {}", createMessage(e));
        returnCode = 1;
      }
    }
    if (xlsx) {
      File xlsxFile = determineFileName(new File(targetDirectory(), "analysis-results.xlsx"));
      try (FileOutputStream fos = new FileOutputStream(xlsxFile)) {
        new ExcelWriter().writeResultsToExcel(converter.createLineItemDTOList(results), fos);
        LOG_CLI.info("Created {}", xlsxFile);
      } catch (IOException | RuntimeException e) {
        LOG_CLI.error("Error while creating xlsx results: {}", createMessage(e));
        returnCode = 1;
      }
    }
    if (json) {
      File jsonFile = determineFileName(new File(targetDirectory(), "analysis-results.json"));
      // JSON is specified as UTF-8 (RFC 8259); pin the charset so an explicit
      // -Dfile.encoding override can't corrupt the machine-readable report
      try (Writer fw = Files.newBufferedWriter(jsonFile.toPath(), StandardCharsets.UTF_8)) {
        converter.writeJsonFile(results, fw);
        LOG_CLI.info("Created {}", jsonFile);
      } catch (IOException | RuntimeException e) {
        LOG_CLI.error("Error while creating json results: {}", createMessage(e));
        returnCode = 1;
      }
    }
    if (expressions) {
      File expressionsFile = determineFileName(new File(targetDirectory(), "expressions.json"));
      try (Writer fw = Files.newBufferedWriter(expressionsFile.toPath(), StandardCharsets.UTF_8)) {
        converter.writeExpressionsFile(results, fw);
        LOG_CLI.info("Created {}", expressionsFile);
      } catch (IOException | RuntimeException e) {
        LOG_CLI.error("Error while creating expressions file: {}", createMessage(e));
        returnCode = 1;
      }
    }
    if (markdown) {
      File markdownFile = determineFileName(new File(targetDirectory(), "analysis-results.md"));
      try (FileWriter fw = new FileWriter(markdownFile)) {
        converter.writeMarkdownFile(results, fw);
        LOG_CLI.info("Created {}", markdownFile);
      } catch (IOException | RuntimeException e) {
        LOG_CLI.error("Error while creating markdown results: {}", createMessage(e));
        returnCode = 1;
      }
    }
  }

  private boolean createTargetDirectory() {
    File directory = targetDirectory();
    Path path = directory == null ? Path.of(".") : directory.toPath();
    try {
      Files.createDirectories(path);
      return true;
    } catch (IOException e) {
      LOG_CLI.error("Error while creating target directory {}: {}", path, createMessage(e));
      returnCode = 1;
      return false;
    }
  }

  protected abstract File targetDirectory();

  private CheckedModels checkModels(Map<File, ModelInstance> modelInstances) {
    Map<File, ModelInstance> successfullyCheckedModels = new LinkedHashMap<>();
    List<DiagramCheckResult> results = new ArrayList<>();
    for (Entry<File, ModelInstance> modelInstance : modelInstances.entrySet()) {
      DiagramCheckResult result = checkModel(modelInstance);
      if (result != null) {
        successfullyCheckedModels.put(modelInstance.getKey(), modelInstance.getValue());
        results.add(result);
      }
    }
    return new CheckedModels(successfullyCheckedModels, results);
  }

  private DiagramCheckResult checkModel(Entry<File, ModelInstance> modelInstance) {
    String modelIdentifier = modelIdentifier(modelInstance.getKey());
    try {
      return converter.check(
          modelIdentifier,
          modelInstance.getValue(),
          ConverterPropertiesFactory.getInstance().merge(converterProperties()));
    } catch (Exception e) {
      LOG_CLI.error("Problem while converting {}: {}", modelIdentifier, createMessage(e));
      returnCode = 1;
      return null;
    }
  }

  protected abstract Map<File, ModelInstance> modelInstances();

  protected String modelIdentifier(File modelFile) {
    return modelFile.getAbsolutePath();
  }

  protected DefaultConverterProperties converterProperties() {
    DefaultConverterProperties properties = new DefaultConverterProperties();
    properties.setDefaultJobType(defaultJobType);
    properties.setPlatformVersion(platformVersion);
    properties.setAppendDocumentation(documentation || onlyTaskAndWarning);
    properties.setAppendDocumentationOnlyTaskAndWarning(onlyTaskAndWarning);
    properties.setAppendElements(!disableAppendElements);
    properties.setKeepJobTypeBlank(keepJobTypeBlank);
    properties.setAlwaysUseDefaultJobType(alwaysUseDefaultJobType);
    properties.setAddDataMigrationExecutionListener(addDataMigrationExecutionListener);
    properties.setDataMigrationExecutionListenerJobType(dataMigrationExecutionListenerJobType);
    properties.setExpressionMappings(expressionMappings);

    return properties;
  }

  private File prefixFileName(File file) {
    return new File(file.getParentFile(), prefix + file.getName());
  }

  private File determineFileName(File file) {
    File newFile = file;
    int counter = 0;
    while (!override && newFile.exists()) {
      counter++;
      String fileName = file.getName();
      String fileEnding = fileEnding(fileName);
      newFile =
          new File(
              file.getParentFile(),
              fileName.substring(0, fileName.length() - fileEnding.length())
                  + " ("
                  + counter
                  + ")"
                  + fileEnding);
    }
    return newFile;
  }

  private String fileEnding(String fileName) {
    return Arrays.stream(DiagramType.values())
        .flatMap(diagramType -> diagramType.getFileEndings().stream())
        .filter(fileName::endsWith)
        .max(Comparator.comparingInt(String::length))
        .orElseGet(() -> {
          String extension = FilenameUtils.getExtension(fileName);
          return extension.isEmpty() ? "" : "." + extension;
        });
  }

  protected String createMessage(Exception e) {
    StringBuilder message = new StringBuilder(exceptionMessage(e));
    Throwable ex = e.getCause();
    while (ex != null) {
      message.append(",").append("\n").append("caused by: ").append(exceptionMessage(ex));
      ex = ex.getCause();
    }
    return message.toString();
  }

  private String exceptionMessage(Throwable t) {
    return t.getMessage() != null ? t.getMessage() : t.getClass().getName();
  }

  private record CheckedModels(
      Map<File, ModelInstance> modelInstances, List<DiagramCheckResult> results) {}
}
