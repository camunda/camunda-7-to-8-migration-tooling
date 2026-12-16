# Camunda 7 to 8 Diagram Converter

A tool for analyzing and converting Camunda 7 models (BPMN & DMN) to Camunda 8 format. The Diagram Converter:

- Analyzes Camunda 7 models to identify tasks required for migration to Camunda 8.
- Converts those models to Camunda 8 format.
- Can be extended to accommodate special requirements.

For Camunda 8.10 targets, the converter also maps C7 call-activity business-key
propagation to `zeebe:calledElement businessId`, static execution-listener fields
to listener task headers, and dynamic DMN decision version-tag expressions to FEEL.
It also converts JUEL-wrapped static Spin JSON literals such as `${S('...')}` and simple
`.prop("key").stringValue()` accessors to FEEL; unsupported Spin calls, Spin literals or bare
`.prop("key")` accessors embedded in text, and JSON keys or strings without an exact FEEL
literal form remain review tasks.

## Online Availability

The Diagram Converter is available online at [https://diagram-converter.camunda.io/](https://diagram-converter.camunda.io/), hosted by Camunda. Your diagrams are transiently processed - we don't store any of your data.

The results view provides searchable, sortable tables for batch files and per-file findings, with severity filters and clear action categories in per-file severity cells. Findings that are unavailable in the selected target but supported in a later release include a planned target version.

## Excel analysis reports

Analyzer results and CSV, JSON, XLSX, and CLI exports include `plannedTargetVersion` when a finding has a known later supported release. This value comes from the same feature availability metadata used during analysis. The XLSX report keeps the current findings on the `AnalysisResults` tab. Its `AnalysisSummary` and `PivotTable` tabs use pivot tables and charts; in Excel Protected View, they may appear blank because Excel cannot refresh them. Select **Enable Editing** to display the current summaries, or inspect `AnalysisResults` while the workbook remains read-only.

## Expression mappings

Most Camunda 7 JUEL expressions are transformed to FEEL automatically, but method calls and other
complex expressions need a manual translation. To translate them in one batch instead of per
diagram:

1. **Export the expressions.** Download them with **Download expressions** in the web
   application, request `application/vnd.camunda.expressions+json` from `POST /check`, or run the
   CLI with `--expressions --check`. The `expressions.json` file lists every expression found in
   the diagrams once, even if several elements or diagrams use it. BPMN expressions are values
   with a `${...}` or `#{...}` wrapper. In DMN, the export also includes the text of input
   expressions and literal expressions, which need no wrapper:

   ```json
   [
     {
       "camunda7Expression": "${owner}",
       "camunda8Expression": "=owner",
       "status": "TRANSFORMED",
       "locations": [
         { "filename": "invoice.bpmn", "elementId": "approve", "context": "Assignee" }
       ]
     },
     {
       "camunda7Expression": "${groupService.groupsOf(owner)}",
       "camunda8Expression": null,
       "status": "MANUAL_TRANSLATION_REQUIRED",
       "locations": [
         { "filename": "invoice.bpmn", "elementId": "approve", "context": "Candidate groups" }
       ]
     }
   ]
   ```
2. **Translate the expressions.** Fill in each `camunda8Expression` that is `null`, and correct
   any automatic transformation you want to change. You can translate manually or with AI, for
   example with the [FEEL Copilot](https://feel-copilot.camunda.com/).
3. **Feed the mappings back.** Upload the file as **Expression mappings (JSON)** in the
   advanced options of the web application, send it as the `expressionMappings` form field to
   `POST /check`, `POST /convert` or `POST /convertBatch`, or pass it to the CLI with
   `--expression-mappings expressions.json`.

During conversion, each Camunda 7 expression that matches a `camunda7Expression` exactly is
replaced with its `camunda8Expression` instead of being transformed automatically. Leading and
trailing whitespace is ignored when matching. An `INFO` message records every replacement.

Mapping rules:

- The mapped value is used verbatim. Start FEEL expressions for BPMN attributes with `=`, as in
  the exported file. In DMN, a leading `=` is removed, so an expression used in both BPMN and DMN
  needs only one mapping. The exported `camunda8Expression` of a DMN expression has this leading
  `=` as well.
- A mapped DMN expression is used as written. The converter does not rewrite its references to
  the outputs of required decisions and does not add decision requirements for it.
- Entries without a `camunda8Expression` are ignored, so you can feed back a partially translated
  file.
- Only `camunda7Expression` and `camunda8Expression` are read. `status` and `locations` are
  informational. Instead of the exported list, you can also provide a JSON object that maps each
  Camunda 7 expression to its Camunda 8 expression, for example
  `{"${groupService.groupsOf(owner)}": "=groupsByOwner[owner]"}`.
- Mapping the same Camunda 7 expression to different Camunda 8 expressions is rejected,
  including duplicate keys in the JSON object form.
- Job types derived from delegate expressions are not part of the export and are not replaced.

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
The converter adds an empty `context` only when no existing Zeebe or Camunda input
mapping already targets `context` or one of its fields (such as `context.order`). Existing
inputs for `script.type`, `script.language`, `script.resource` or `script.embedded` are reused
when they match the converted value (`script.type` only as the static value the template's
dropdown expects, such as `embedded`); otherwise they are kept and reported as a task. An existing
input for the whole `script` object is kept as well: the converter then adds no `script.*` inputs
and reports each one it skipped as a task. The connector element template replaces any
Camunda 7 `modelerTemplate`/`modelerTemplateVersion` on the task. The connector detects a resource's language from
its file suffix (`.js`, `.groovy`, `.gvy`, `.gy`, `.gsh`, `.kt`, `.mustache`), so
a resource whose suffix is missing, unsupported (also when `scriptFormat` is absent) or does not match
`scriptFormat` is reported as a task. External script resources without a scheme or with `classpath://` are rewritten to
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

### Trying Camunda 7 models with Camunda 8 Run

For a step-by-step workflow to analyze and convert Camunda 7 models, then deploy
them to a local Camunda 8 Run environment, see the
[Camunda 8 Run guide](./C8RUN_GUIDE.md).

### How to Extend Diagram Conversion

Use a custom extension when your BPMN models contain organization-specific
conventions that the default converter cannot map, for example:

- Convert a custom Camunda 7 attribute into the Camunda 8 job type, task
  headers, or extension elements your workers expect.
- Preserve source-model details in the converted BPMN for reviewers or
  downstream tools. The example preserves exclusive-gateway conditions as a
  Zeebe property.
- Report domain-specific constructs that need review or manual migration, or
  add context to the converter's findings.

Extensions use the core Java SPI: a visitor inspects BPMN elements and
attributes, then can schedule a conversion or add a finding. Conversion logic
applies XML changes during the conversion phase. This is a code-level extension
for applications embedding the converter, not a setting in the hosted web
application. See the [core module documentation](core/README.md) for embedding
and custom bootstrapping, and the [extension example project](extension-example/)
for working examples, including mapping a service-task topic to a task header
and job type.

## Contributing

See the [contribution guidelines](../README.md#contributing).

## License

The source files in this repository are made available under the [Camunda License Version 1.0](../CAMUNDA-LICENSE-1.0.txt).
