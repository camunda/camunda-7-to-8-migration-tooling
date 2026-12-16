# Diagram Converter CLI

The command-line interface for the Camunda 7 to 8 Diagram Converter. It can convert diagrams from the local file system or directly from a running Camunda 7 process engine.

For usage documentation, see the [official documentation](https://docs.camunda.io/docs/guides/migrating-from-camunda-7/migration-tooling/diagram-converter/).

To convert the latest BPMN and DMN definitions from a running Camunda 7 engine, use the `engine` subcommand with the engine REST URL. Converted diagrams are written directly into the target directory (resource subdirectories are flattened); the CLI creates the target directory if it does not already exist.

```shell
java -Dfile.encoding=UTF-8 -jar camunda-7-to-8-diagram-converter-cli-{version}.jar engine http://localhost:8080/engine-rest --target-directory .camunda-migration/c7-models --platform-version 8.10
```

The `--platform-version` option accepts Camunda 8.0 through 8.11 targets.
It defaults to Camunda 8.10, the latest stable target. Use 8.9 for the earlier
stable version, 8.8 for the oldest supported version, or 8.11 for the next
version.

Choose the version where the converted model will run: `--platform-version`
controls version-specific conversions and compatibility findings. For example,
inclusive-gateway joins and execution listeners are available from 8.6, and
job-priority definitions are supported from 8.10.

The engine mode supports optional Basic authentication with `--username` and `--password`, and writes converted files plus optional analysis reports to the target directory. It does not provide direct database or OIDC acquisition.

Use `--documentation` to append all findings to BPMN element documentation, or
`--only-task-and-warning` to append only TASK and WARNING findings.

Use `--expressions` to write all expressions found in the diagrams, without duplicates, to
`expressions.json` in the target directory. After translating the missing expressions, pass the
file back with `--expression-mappings <file>` to replace the matching expressions during
conversion. See [Expression mappings](../README.md#expression-mappings).

> **Security note:** passing `--password` on the command line can expose the secret in shell history and OS process listings. Use a trusted environment and consider temporary or dedicated credentials.

## Shell Completion

Packaging the CLI embeds a Bash/Zsh completion script in the self-contained
JAR as `camunda-7-to-8-diagram-converter-cli_completion.sh`. Extract the script
and define a shell function with the command name it targets:

```shell
CLI_JAR="/path/to/camunda-7-to-8-diagram-converter-cli-<version>.jar"
unzip -p "$CLI_JAR" camunda-7-to-8-diagram-converter-cli_completion.sh > "$HOME/camunda-7-to-8-diagram-converter-cli_completion.sh"
camunda-7-to-8-diagram-converter-cli() {
  java -Dfile.encoding=UTF-8 -jar "$CLI_JAR" "$@"
}
source "$HOME/camunda-7-to-8-diagram-converter-cli_completion.sh"
```

For permanent completion, keep the `CLI_JAR` assignment and command function
from above in your shell startup file. In Bash, source the completion script
there or install it in a Bash completion directory. In Zsh, source the script
from your `.zshrc` instead of adding it to `$fpath`; the generated script
initializes Bash completion compatibility when sourced.

## Developer Notes

### File Encoding on Windows

When running the CLI on Windows with diagrams containing special characters (e.g., Umlaute), add the Java option `-Dfile.encoding=UTF-8`:

```shell
java -Dfile.encoding=UTF-8 -jar camunda-7-to-8-diagram-converter-cli-{version}.jar local myDiagram.bpmn
```

### Supported File Extensions

Diagrams must have the `.bpmn`, `.bpmn20.xml`, `.dmn`, or `.dmn11.xml` file ending to be processed.

Camunda 7 form files (`.form`) are converted as well. The converter updates the platform metadata (`executionPlatform` becomes `Camunda Cloud`, `executionPlatformVersion` becomes the target platform version) and transforms exact simple JUEL variable references such as `${customerName}` or `#{customerName}` in component properties to FEEL (`= customerName`). Each transformation is reported for review. Complex expressions, interpolation, method calls, and Camunda 7 execution context references remain unchanged and are reported as tasks for manual migration. The schema version and deprecated component properties are preserved because changing them without a schema-aware migration could alter form behavior; the JSON may be re-formatted. Form files are analyzed but not exported in `--check` mode.
