# Diagram Converter Webapp

To try the converter without a file, select **Load example** in **Add files**.
Choose your conversion settings, then select **Analyze and convert**. Open the
results preview to see how the converter handles a Camunda 7 external task,
a JUEL routing condition, user task assignments, and a Java delegate expression
that needs follow-up.

The webapp accepts Camunda Forms (`.form` files) alongside BPMN and DMN models.
Forms are converted by updating their platform metadata and transforming exact
simple JUEL variable references such as `${customerName}` or `#{customerName}`
in component properties to FEEL (`= customerName`). Each transformation is
reported for review. Complex expressions remain unchanged and are reported as
tasks for manual migration. Schema versions and deprecated component properties are
preserved because changing them without a schema-aware migration could alter
form behavior. Forms can be opened as a read-only rendered preview from the
results list. Preview dialogs let you move through the batch or jump directly
to the next file with findings. In a BPMN preview, hover over an element with
check results to show a link to its matching rows in the findings table. Focus
an element with check results and press Enter or Space, or click or tap it, to
select the element and jump to those results.

If the converter fails while analyzing an element, the analysis continues and
the error is reported alongside the findings: the results list and findings
summary flag the affected files, and the preview lists each failed element with
its error message and technical details. The findings for those elements may be
incomplete, so review them manually. Diagrams that are already Camunda 8
diagrams are rejected before analysis, and the error message is shown for the
file.

## Rest API

### CORS policy

The hosted webapp intentionally allows browser requests only from its own origin.
The default configuration rejects cross-origin requests with HTTP 403 before they
reach the converter, and it does not enable credentials. This prevents unrelated
websites from submitting conversion work through visitors' browsers while keeping
the anonymous REST API available to clients without an `Origin` header, such as
`curl`, CI jobs, and scripts; CORS does not apply to those clients.

Additional browser origins can be explicitly configured with
`webapp.cors.allowed-origins`, for example by activating the `dev` profile:

```bash
java -jar target/camunda-7-to-8-diagram-converter-webapp-*.jar --spring.profiles.active=dev
```

To use the Vite development server, start the backend with the `dev` profile as
shown above. The profile permits `http://localhost:5173`; the Vite development
server proxies API requests to `http://localhost:8080` and forwards the browser's
`Origin` header, so the profile is required for `npm run dev`.

`POST /check`: Check required tasks for Camunda 7 to 8 migration for all provided models

- Request:
  - Format: `FormData`
  - Fields
    - `file` (`MultipartFile`): 1..n BPMN, DMN or form file(s) _(mandatory)_
    - `adapterJobType` (`String`): type of the job all service tasks formerly
      implemented as delegates or expressions should have. _(optional)_
    - `platformVersion` (`String`): version of the target platform _(optional)_
    - `adapterEnabled` (`Boolean`): whether the adapter job type should be set in the converted diagram _(default: `true`)_
    - `expressionMappings` (`MultipartFile`): JSON file that maps Camunda 7
      expressions to Camunda 8 expressions. See
      [Expression mappings](../README.md#expression-mappings) _(optional)_
  - Headers
    - `Accept`: Either `application/json`, `application/vnd.camunda.analysis+json`, `application/vnd.camunda.expressions+json`, `text/csv` or `application/vnd.openxmlformats-officedocument.spreadsheetml.sheet`
- Response:
  - `200`: Everything fine. The body contains a
    [check results](https://github.com/camunda/camunda-7-to-8-migration-tooling/blob/main/diagram-converter/core/src/main/java/io/camunda/migration/diagram/converter/DiagramCheckResult.java),
    either in `application/json` format or flattened as `text/csv` or an XLSX file.
    In `application/json`, each check result includes an `errors` array grouped by `bpmnElement`,
    `elementTree`, and `visitorName`; each group's `details` contain the error `message` and
    `stacktrace`.
    With `application/vnd.camunda.expressions+json`, the body is an
    `expressions.json` attachment that lists every expression once, with its
    automatic or mapped Camunda 8 translation, its status and its locations.
  - `400`: A diagram or the expression mappings file is invalid.

`POST /convert`: convert the provided BPMN, DMN or form model from Camunda 7 to 8

- Request:
  - Format: `FormData`
  - Fields
    - `file` (`MultipartFile`): BPMN, DMN or form file _(mandatory)_
    - `appendDocumentation` (`Boolean`): whether the check results should also
      be added to the documentation of each BPMN element _(default: `false`)_
    - `appendDocumentationOnlyTaskAndWarning` (`Boolean`): whether only TASK and
      WARNING check results should be added to BPMN element documentation. This
      also enables documentation appending _(default: `false`)_
    - `defaultJobType` (`String`): default job type for converted delegates
      when `alwaysUseDefaultJobType` is enabled _(optional)_
    - `platformVersion` (`String`): version of the target platform _(optional)_
    - `keepJobTypeBlank` (`Boolean`): whether converted delegates should keep
      their job type blank _(default: `false`)_
    - `alwaysUseDefaultJobType` (`Boolean`): whether every converted delegate
      should use the default job type _(default: `false`)_
    - `addDataMigrationExecutionListener` (`Boolean`): whether to add a data
      migration execution listener to blank start events _(default: `false`)_
    - `dataMigrationExecutionListenerJobType` (`String`): job type for the data
      migration execution listener _(default: `migrator`)_
    - `preserveOriginalFilename` (`Boolean`): use the uploaded filename (without
      its directory path) instead of the `converted-c8-` prefix _(default: `false`)_
    - `expressionMappings` (`MultipartFile`): JSON file that maps Camunda 7
      expressions to Camunda 8 expressions. Invalid files are rejected with `400`.
      See [Expression mappings](../README.md#expression-mappings) _(optional)_
- Response:
  - `200`: Everything fine. The body contains the converted model. The header
    contains a `Content-Disposition` field that declares this as attachment and
    holds a filename. The `Content-Type` is `application/bpmn+xml`,
    `application/dmn+xml` or `application/json` for forms.

`POST /convertBatch`: Convert all provided models from Camunda 7 to 8 and return a ZIP file

The optional `preserveOriginalFilename` form field has the same behavior as for
`POST /convert`: when enabled, ZIP entries use each uploaded filename without its
directory path or the `converted-c8-` prefix. Duplicate entry names are
disambiguated by appending ` (1)`, ` (2)`, and so on before the extension. The
optional `expressionMappings` form field also behaves as for `POST /convert`.
