# Try converted Camunda 7 models with Camunda 8 Run

This guide describes an iterative local workflow for converting Camunda 7
process models and trying them with Camunda 8 Run (c8run). c8run is a local
development environment, not a production runtime.

The Diagram Converter converts BPMN, DMN, and Camunda 7 form files. It does not
migrate process instances, Java delegates, application code, or runtime data.
Plan and implement those parts of the migration separately. Converted models
can still require manual changes before they are ready to deploy.

## Choose how to run the converter

The converter is a separate application or library; it does not install into or
run inside c8run.

|             Option              |                                                 Use it when                                                 |                                                                           How it fits with c8run                                                                           |
|---------------------------------|-------------------------------------------------------------------------------------------------------------|----------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| **CLI JAR (recommended)**       | You want to work from a checked-out project, process files in batches, or automate analysis and conversion. | Run it from a terminal while c8run runs separately. The CLI does not need a server port.                                                                                   |
| **Webapp JAR or hosted webapp** | You want to inspect and convert models through a browser.                                                   | The local webapp defaults to port `8080`, which c8run also uses. Start the webapp on another port, such as `8090`, or use the hosted webapp.                               |
| **Core Java library**           | You are building a custom migration tool or application workflow.                                           | Add the converter core to your Java application and call its analysis and conversion APIs. Your application is responsible for input, output, and presenting the findings. |

For installation details and the full CLI and REST API references, see the
[Diagram Converter documentation](https://docs.camunda.io/docs/guides/migrating-from-camunda-7/migration-tooling/diagram-converter/),
the [CLI README](./cli/README.md), the [webapp README](./webapp/README.md),
and the [core README](./core/README.md).

## Recommended iterative workflow

Use the Camunda 7 models from version control as the source of truth. If the
latest deployed models are only in a running Camunda 7 engine, the CLI's
`engine` mode can fetch diagrams through its REST API; it does not connect
directly to the engine database.

1. **Start c8run.** Install Camunda 8 Run and Desktop Modeler by following the
   [c8run installation guide](https://docs.camunda.io/docs/self-managed/quickstart/developer-quickstart/c8run/install-start/).
   On macOS or Linux, start it from its installation directory:

   ```bash
   ./c8run start
   ```

   c8run uses port `8080` by default. Keep it running while you convert, deploy,
   and test models.

2. **Analyze the Camunda 7 models before converting.** Download the CLI JAR from
   [GitHub Releases](https://github.com/camunda/camunda-7-to-8-migration-tooling/releases)
   and choose the Camunda 8 target version that matches your c8run version. For
   example, to analyze all supported files under `./c7-models` for Camunda 8.10:

   ```bash
   java -jar camunda-7-to-8-diagram-converter-cli-{version}.jar \
     local ./c7-models --check --json --platform-version 8.10
   ```

   `--check` analyzes the models without exporting converted diagrams.
   `--json` writes `analysis-results.json` next to the input directory's files.
   You can also use `--csv`, `--xlsx`, or `--md` to export the findings in other
   formats.

3. **Review and resolve the findings.** Findings are grouped by severity:
   `TASK` means manual changes are required, `WARNING` identifies concepts
   without a direct Camunda 8 mapping, and `REVIEW` asks you to verify an
   automated transformation. `INFO` findings need no action. The converter's
   analysis is migration guidance, not a guarantee that a model or its
   application will behave identically at runtime. Review expressions,
   delegates, listeners, and other changed behavior alongside the corresponding
   application code.

4. **Convert the models.** Once you have reviewed the analysis, convert a
   fresh working copy of the models, so the Camunda 7 sources stay unchanged
   and no output from an earlier run is converted again:

   ```bash
   rm -rf ./c8-models && cp -R ./c7-models ./c8-models
   java -jar camunda-7-to-8-diagram-converter-cli-{version}.jar \
     local ./c8-models --json --platform-version 8.10
   ```

   `local` mode scans the input directory recursively and has no separate
   output directory option. Converted files are written alongside the copied
   inputs with the default `converted-c8-` filename prefix, and an analysis
   report is written. Do not run `local` mode on a directory that already
   contains `converted-c8-` files: the CLI would treat those Camunda 8 outputs
   as new inputs. `--override` only allows existing output files to be
   replaced; it does not exclude them from the scan. Review the converted
   diagrams before deploying them. Keep any Camunda 8-only manual edits outside
   `./c8-models` (for example, in a patch or separate working copy): step 6
   recreates this directory and deletes its contents.

   If you need to fetch diagrams from a running Camunda 7 engine instead, use
   `engine` mode with its REST API URL and set `--target-directory` to a
   separate output directory. The Camunda 7 engine must run on a different
   host or port than c8run; this example assumes it listens on port `8081`:

   ```bash
   java -jar camunda-7-to-8-diagram-converter-cli-{version}.jar \
     engine http://localhost:8081/engine-rest \
     --target-directory ./converted-c8 \
     --json --platform-version 8.10
   ```
5. **Deploy and test with c8run.** Deploy the reviewed converted BPMN files
   together with every converted DMN and form file they reference, before you
   start process instances. Otherwise, business rule tasks cannot find their
   decisions and user tasks cannot display their forms. Check the
   `bindingType` of each linked form, called decision, and called process:
   resources referenced with `bindingType="deployment"` must be part of the same
   deployment as the referencing process, so deploying them separately is not
   enough. Resources referenced with `latest` or `versionTag` binding only need
   to be deployed to c8run before the process uses them.

   You can deploy files from Desktop Modeler using the local c8run connection.
   To deploy a process together with its linked resources in one deployment,
   use the Orchestration Cluster REST API, for example:

   ```bash
   curl -X POST http://localhost:8080/v2/deployments \
     -F 'resources=@./c8-models/converted-c8-order-process.bpmn' \
     -F 'resources=@./c8-models/converted-c8-order-decision.dmn' \
     -F 'resources=@./c8-models/converted-c8-approve-order.form'
   ```

   Add credentials to the request if you enabled API authentication in c8run.
   Start test process instances and verify the paths, variables, decisions,
   timers, and job workers your application depends on. A successfully converted
   XML file does not establish that the required Camunda 8 workers or application
   integrations are in place.

6. **Repeat.** Keep making changes against the Camunda 7 source and rerun
   analysis and conversion as needed. Recreate the working copy before each
   conversion run, as shown in step 4. After conversion, reapply and review any
   Camunda 8-only manual edits you saved outside `./c8-models`; do not assume
   those changes can be made to the Camunda 7 source or will survive a rerun.
   Review each new report and redeploy the changed output to c8run to validate
   the next iteration. When analyzing more than once, the CLI preserves existing
   report files by creating a numbered filename; use `--override` if you want to
   replace the previous report.

## Run the webapp beside c8run

If you prefer the browser UI, run the local webapp JAR on a port other than
c8run's default `8080`:

```bash
java -jar camunda-7-to-8-diagram-converter-webapp-{version}.jar \
  --server.port=8090
```

Open `http://localhost:8090/`, upload the Camunda 7 models, select the same
Camunda 8 target version as c8run, and analyze and convert them. Review the
findings and converted files before deploying the output and its linked
resources to c8run, as described in step 5 of the workflow above.

For automation, the local webapp exposes `POST /check` for analysis and
`POST /convert` for conversion. Both accept multipart file uploads; include
`platformVersion` to select the target runtime version. For example:

```bash
curl -X POST http://localhost:8090/check \
  -H 'Accept: application/json' \
  -F 'file=@./c7-models/order-process.bpmn' \
  -F 'platformVersion=8.10'
```

See the [webapp README](./webapp/README.md) for request fields and response
formats.
