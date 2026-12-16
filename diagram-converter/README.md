# Camunda 7 to 8 Diagram Converter

A tool for analyzing and converting Camunda 7 models (BPMN & DMN) to Camunda 8 format. The Diagram Converter:

- Analyzes Camunda 7 models to identify tasks required for migration to Camunda 8.
- Converts those models to Camunda 8 format.
- Can be extended to accommodate special requirements.

For Camunda 8.10 targets, the converter also maps C7 call-activity business-key
propagation to `zeebe:calledElement businessId`, static execution-listener fields
to listener task headers, and dynamic DMN decision version-tag expressions to FEEL.

## Online Availability

The Diagram Converter is available online at [https://diagram-converter.camunda.io/](https://diagram-converter.camunda.io/), hosted by Camunda. Your diagrams are transiently processed - we don't store any of your data.

The results view provides searchable, sortable tables for batch files and per-file findings, with severity filters and clear action categories in per-file severity cells. Findings that are unavailable in the selected target but supported in a later release include a planned target version.

## Excel analysis reports

Analyzer results and CSV, JSON, XLSX, and CLI exports include `plannedTargetVersion` when a finding has a known later supported release. This value comes from the same feature availability metadata used during analysis. The XLSX report keeps the current findings on the `AnalysisResults` tab. Its `AnalysisSummary` and `PivotTable` tabs use pivot tables and charts; in Excel Protected View, they may appear blank because Excel cannot refresh them. Select **Enable Editing** to display the current summaries, or inspect `AnalysisResults` while the workbook remains read-only.

## Documentation

For installation and usage instructions, see the [official documentation](https://docs.camunda.io/docs/guides/migrating-from-camunda-7/migration-tooling/diagram-converter/).

### Choosing a target platform version

Set the target to the Camunda 8 version where the converted model will run.
`platformVersion` controls version-specific conversions and compatibility
findings; use an older target when you are deploying to an older Camunda 8
release rather than the latest stable version. The webapp offers targets 8.0
through 8.11; 8.8 is the oldest supported release, 8.10 is the default and
latest stable, and 8.11 is the next version. The CLI accepts 8.0 through 8.11
with `--platform-version` and defaults to 8.10.

Version-specific behavior includes inclusive-gateway joins and execution
listeners, both available from 8.6, and Camunda 8.10's
`zeebe:jobPriorityDefinition` conversion. For example, a Camunda 7 job priority
is reported as unsupported for an 8.9 target but is converted for an 8.10 target.

By default, non-FEEL script tasks are converted to the community
[Script Connector](https://github.com/camunda-community-hub/script-connector)
(`io.camunda.community:script-connector:1`). Install the connector in the target
runtime and map the process variables the script needs into its `context` input.
External script resources without a scheme or with `classpath://` are rewritten to
the connector's `classpath:` form, so the script must be on the connector runtime's
classpath. `deployment://` resources, expressions and other schemes cannot be loaded
by the connector and are reported as tasks for manual migration. FEEL scripts remain in-engine for
Camunda 8.2 and later; older targets keep the legacy script job type.

See it in action in the **[Camunda 7 to 8 Migration Example](https://github.com/camunda-community-hub/camunda-7-to-8-migration-example)**.

## Understanding Conversions

To understand what conversions will be applied, have a look at the [BPMN Conversion Test Cases YAML](core/src/test/resources/BPMN_CONVERSION.yaml) - as this lists given Camunda 7 BPMN snippets, and the expected Camunda 8 snippet of the transformed BPMN. For example:

```yaml
- name: Service Task with delegateExpression
  givenBpmn: |
    <bpmn:serviceTask id="serviceTask" name="Service Task" camunda:delegateExpression="${myDelegate}" />
  expectedBpmn: |
    <bpmn:serviceTask completionQuantity="1" id="serviceTask" implementation="##WebService" isForCompensation="false" name="Service Task" startQuantity="1">
      <extensionElements>
         <zeebe:taskHeaders>
         <zeebe:header key="delegateExpression" value="${myDelegate}"/>
         </zeebe:taskHeaders>
         <zeebe:taskDefinition type="myDelegate"/>
      </extensionElements>
    </bpmn:serviceTask>
  expectedMessages: |
    <conversion:message severity="REVIEW">Delegate class or expression '${myDelegate}' has been transformed to job type 'myDelegate'.</conversion:message>
```

## Development

### Building from Source

**Requirements**:
- Java 21 or higher
- Maven 3.6+

**Steps**:

1. Clone the repository:

   ```shell
   git clone https://github.com/camunda/camunda-7-to-8-migration-tooling.git
   cd camunda-7-to-8-migration-tooling/diagram-converter
   ```
2. Build the project:

   ```shell
   mvn clean install
   ```

The `qa` module contains integration tests that run the packaged CLI jar against Camunda 7 and Camunda 8 in Docker containers (via [Testcontainers](https://testcontainers.com/)). They run as part of `mvn verify` and are skipped when no Docker environment is available.

### Embedding into your own Java Applications

You can embed the core diagram conversion as a library into your own Java application. See the [core module documentation](core/README.md) for details.

### How to Extend Diagram Conversion

You can extend diagram conversion by leveraging the SPI. See the [extension example project](extension-example/) for a reference implementation.

## Contributing

See the [contribution guidelines](../README.md#contributing).

## License

The source files in this repository are made available under the [Camunda License Version 1.0](../CAMUNDA-LICENSE-1.0.txt).
