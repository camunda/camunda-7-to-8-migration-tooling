# Camunda 7 to 8 Data Migrator

[![Java Version](https://img.shields.io/badge/Java-21-blue)](https://www.oracle.com/java/technologies/downloads/#java21)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.x-brightgreen)](https://spring.io/projects/spring-boot)
[![Status](https://img.shields.io/badge/Status-In%20Development-yellow)](https://github.com/camunda/camunda-7-to-8-migration-tooling)

A tool for migrating Camunda 7 process instances and related data to Camunda 8. This migrator helps organizations seamlessly transition their process instances while preserving execution state and variables ensuring minimal disruption to ongoing business processes.

Please see the official documentation for more details: [Camunda 7 to 8 Migration Guide](https://docs.camunda.io/docs/next/guides/migrating-from-camunda-7/migration-tooling/data-migrator/).

## Table of Contents

- [Key Features](#key-features)
- [Supported Camunda 8 Versions](#supported-camunda-8-versions)
- [Prerequisites](#prerequisites)
- [Installation & Setup](#installation--setup)
- [Auto-deployment of Camunda 8 Resources](#auto-deployment-of-camunda-8-resources)
- [Development](#development)
- [Contributing](#contributing)
- [License](#license)

## Key Features

- **State-preserving migration**: Maintains the exact execution state of running process instances
- **Variable data migration**: Converts and migrates process variables with proper type handling
- **Validation and verification**: Pre-migration validation to ensure successful migration
- **Skip and retry capabilities**: Handle problematic instances gracefully with retry options
- **Detailed logging and reporting**: Comprehensive logging for monitoring migration progress
- **Database flexibility**: Support for multiple database vendors (H2, PostgreSQL, Oracle, MySQL, MariaDB, SQL Server)

### Converting XML Variables to JSON

By default, XML Object variables (`application/xml`) and Spin XML variables are migrated as strings.
To migrate them as JSON objects instead, so they can be accessed with FEEL in Camunda 8, register the
opt-in `XmlToJsonVariableTransformer` in your `application.yml`:

```yaml
camunda:
  migrator:
    interceptors:
      - class-name: io.camunda.migration.data.impl.interceptor.XmlToJsonVariableTransformer
        properties:                  # optional, defaults shown
          include-root-element: true
          attribute-prefix: "@"
          text-key: "#text"
```

The transformer applies to runtime and history migration and uses these conversion rules:

- Element local names become keys; namespace prefixes and declarations are dropped.
- Attributes become keys with the `attribute-prefix`.
- Repeated sibling elements become an array.
- Elements without attributes and child elements become their trimmed text.
- Text of elements with attributes or child elements is stored under `text-key`.
- All values are strings because XML carries no type information.
- With `include-root-element: false`, the content of the root element becomes the variable value.
- If distinct XML values map to the same JSON key (for example, namespaced attributes with the same local name), conversion is rejected rather than losing data.

For example, `<customer name="Jonny"><phone>111</phone><phone>222</phone></customer>` is migrated as
`{"customer": {"@name": "Jonny", "phone": ["111", "222"]}}`.

Malformed XML, XML with a DOCTYPE declaration, and XML whose values collide under the configured key
mapping are not converted. Runtime migration skips the process instance, and history migration skips the
affected variable or decision instance.

## Supported Camunda 8 Versions

The Data Migrator's current development target is **Camunda 8.11.0-SNAPSHOT**, with **Camunda 8.10.2** as its previous compatibility version. CI checks compatibility against both versions.

## Prerequisites

Before using the Data Migrator, ensure you have:

- **Java 21 or higher** - Required for running the migrator
- **Maven 3.6+** - For building from source (if not using pre-built releases)
- **Running Camunda 8 instance** - Target platform for migration
- **Access to Camunda 7 database** - Source database with process instances to migrate
- **Migrated BPMN models** - Process definitions already converted from C7 to C8 format
- **Network connectivity** - Between migrator, C7 database, and C8 platform

## Installation & Setup

### Option 1: Download Pre-built Release
1. Download the latest release from the [releases page](https://github.com/camunda/camunda-7-to-8-migration-tooling/releases)
2. Extract the archive to your preferred directory
3. Navigate to the extracted directory

### Option 2: Build from Source
```bash
# Clone the repository
git clone https://github.com/camunda/camunda-7-to-8-migration-tooling.git
cd camunda-7-to-8-migration-tooling/data-migrator

# Build the data-migrator module
mvn clean install -DskipTests

# Navigate to the distribution
cd assembly/target
# Extract the generated archive (tar.gz or zip)
```

### Quick Start

```bash
# On Linux/macOS
./start.sh --help

# On Windows
start.bat --help
```

## End-to-End Migration Example

The [migration example](examples/migration/README.md) provisions separate Camunda 7
and Camunda 8 PostgreSQL databases, generates runtime and history data, and runs
the Data Migrator in either mode.

## Auto-deployment of Camunda 8 Resources

The Data Migrator can deploy your migrated Camunda 8 resources (for example BPMN, DMN, and form files) before it starts migrating data. In the distribution, place the files into the `configuration/resources` folder. The start scripts pass this folder to the migrator through the `camunda.migrator.c8.deployment-dir` property.

How it works:

- The deployment runs on every start of the Data Migrator, before any migration mode (`--runtime`, `--history`, `--identity`) and before listing or retrying skipped entities.
- The folder is scanned recursively, so files in subfolders are deployed as well.
- All files are sent to Camunda 8 in a single deployment. If Camunda 8 rejects any file (for example an invalid model or an unsupported file type), the whole deployment fails and the Data Migrator stops without migrating data. Only put deployable Camunda 8 resources into the folder.
- Camunda 8 does not create a new version for a resource whose content is unchanged, so restarting the migrator with the same files does not create duplicate versions.
- If the folder is empty, nothing is deployed. To skip the auto-deployment, leave the folder empty and deploy your resources manually.

Limitations:

- **Hidden files are ignored.** Files that the operating system reports as hidden are not deployed: on Linux and macOS, files whose names start with a dot (for example `.process.bpmn`); on Windows, files with the hidden attribute. Only the file itself is checked, so regular files inside a hidden folder are still deployed.
- **No multi-tenancy support.** Resources are deployed without an explicit tenant ID, so they end up in the Camunda client's default tenant (`<default>` unless configured otherwise). If you use multi-tenancy, deploy your resources manually to the target tenants (for example with Camunda Modeler or the Orchestration Cluster REST API) and leave the folder empty.
- **The folder must exist.** If `camunda.migrator.c8.deployment-dir` points to a folder that does not exist, the Data Migrator fails on start-up. The distribution ships with an empty `configuration/resources` folder; do not delete it.
- Runtime migration requires each migrated model to contain the `migrator` execution listener on its process-level start events. By default, auto-deployment does not add it: either let the Data Migrator add it (see [Auto-adding the migrator execution listener](#auto-adding-the-migrator-execution-listener)) or convert your models with the [Diagram Converter](../diagram-converter/) with the data migration execution listener enabled before placing them in the folder: this option is disabled by default (CLI flag `--add-data-migration-execution-listener`, property `flag.add-data-migration-execution-listener=true`, or `addDataMigrationExecutionListener` in the webapp API).

When you run the Data Migrator application outside the distribution (for example from source), set `camunda.migrator.c8.deployment-dir` to enable the auto-deployment. If the property is not set or is blank, nothing is deployed.

The auto-deployment is triggered only by the Data Migrator application's entry point (`MigratorApp`), which is what the distribution's start scripts launch. If you embed the Data Migrator as a library in your own Spring Boot application, setting `camunda.migrator.c8.deployment-dir` alone does not deploy anything: deploy your resources to Camunda 8 yourself (for example with Camunda Modeler, the Camunda Java client, or the Orchestration Cluster REST API) before starting a migration.

### Auto-adding the migrator execution listener

Set `camunda.migrator.c8.auto-add-migrator-listener: true` to let the auto-deployment add the migrator execution listener to your BPMN models, so you don't have to add it manually or with the Diagram Converter.

How it works:

- Before deploying, the Data Migrator adds an `end` execution listener to every process-level start event (the start events that the runtime validation checks) of each BPMN file (`.bpmn` or `.xml`) in the deployment folder. Start events of event subprocesses are not changed.
- The listener's job type is the configured `camunda.migrator.validation-job-type`, or `camunda.migrator.job-type` (default `migrator`) if no validation job type is set or validation is `DISABLED`.
- Start events that already have a listener of that job type are not changed. If a file already contains the listener on all of these start events, it is deployed unchanged. Your files in the folder are never modified; only the deployed content contains the listener.
- If a BPMN file can't be parsed, the Data Migrator stops without deploying anything or migrating data.

Note: the listener applies to every process instance started at these start events, not only to migrated ones. A process instance started in Camunda 8 by other means waits at its start event until a job worker completes the listener job. To let such instances continue, use a FEEL expression as `validation-job-type`, for example `=if legacyId != null then "migrator" else "noop"`, and complete `noop` jobs with a job worker, or remove the listener from your models once the migration is finished.

## Development

### Building from Source

1. **Clone the repository**:
   ```bash
   git clone https://github.com/camunda/camunda-7-to-8-migration-tooling.git
   cd camunda-7-to-8-migration-tooling/data-migrator
   ```

2. **Build the project**:
   ```bash
   mvn clean install
   ```
   This will build all submodules and execute unit tests. You can restrict the build to the module you are changing by running the same command in the corresponding directory.
   
   The Cockpit plugin module requires Node.js and authenticated access to Camunda's private Maven artifactory. Configure your Camunda Enterprise credentials in `~/.m2/settings.xml` as described in [Apache Maven – Enterprise edition](https://docs.camunda.org/get-started/apache-maven/#enterprise-edition-1).
    You can exclude building the Cockpit plugin by running:
   ```bash
   mvn clean install -pl '!data-migrator/plugins/cockpit'
   ```

3. **Find distribution** in `data-migrator/assembly/target/` directory

4. The **Migrator Cockpit Plugin** can be found in `data-migrator/plugins/cockpit/target` directory

### Running Tests

Execute the full test suite:
```bash
mvn verify
```

Run specific test categories:
```bash
# Unit tests only
mvn test

# Integration tests only
mvn integration-test

# Architecture tests (enforce testing best practices)
mvn test -Dtest=ArchitectureTest
```

Run tests with specific databases:
```bash
# Tests with PostgreSQL 18
mvn verify -Ppostgresql

# Tests with Oracle 23ai
mvn verify -Poracle

# Tests with MySQL 8.0
mvn verify -Pmysql

# Tests with MariaDB 11.8
mvn verify -Pmariadb

# Tests with SQL Server 2022
mvn verify -Psqlserver
```

### CI Integration Test Shards

The runtime H2 integration suite takes about 86 minutes of test time when run
serially. CI reduces its critical path by running six runtime shards in
parallel, balanced by measured per-class test time (about 14 to 15 minutes
each). To run the same runtime coverage locally, run all six profiles:

```bash
mvn verify -Pintegration,runtime-core
mvn verify -Pintegration,runtime-element
mvn verify -Pintegration,runtime-jobtype
mvn verify -Pintegration,runtime-variables
mvn verify -Pintegration,runtime-tenant
mvn verify -Pintegration,runtime-interceptor
```

Each profile includes `ArchitectureTest`. `runtime-core` is the catch-all for
runtime test classes not assigned to another shard, and every runtime class must
run in exactly one shard (`.github/scripts/check_runtime_shards.py` checks this
in CI). To rebalance, move classes between profiles using the measured class
times. History and identity integration tests
are separate profiles (`history-only` and `identity-only`). The database and
Camunda-version compatibility matrix remains scheduled or opt-in for pull
requests, preserving broad vendor coverage without adding that matrix to every
pull request. Further reductions should start by profiling the slowest shard or
tests rather than dropping integration coverage.

### Testing Guidelines

Dependency updates must cover the distribution contents, not only `dependency:tree`.
The migrator uses the individual Spin JSON and Jakarta XML data formats with managed
Jackson dependencies. Do not add `camunda-spin-dataformat-all`: it embeds relocated
Jackson classes that Maven BOM overrides cannot update. The root dependency guard
rejects that bundle and known affected Jackson Core/Databind versions.

`SpinDataFormatsTest` checks JSON/XML round trips and that Spin uses the managed
Jackson implementation. The distribution smoke test also checks Jackson metadata
inside every nested JAR against the configured BOM versions. Run these checks from
the repository root:

```bash
mvn test -pl data-migrator/core -am -Dtest=SpinDataFormatsTest -Dsurefire.failIfNoSpecifiedTests=false
mvn install -pl data-migrator/assembly -am -DskipTests
mvn test -Pintegration -pl data-migrator/qa/integration-tests -Dtest=DistributionSmokeTest#shouldOnlyPackageManagedJacksonVersions
```

Published release archives are immutable. A dependency fix must be included in a
new release; it does not change the contents of an already downloaded archive.

We follow a **black-box testing approach** where tests verify behavior through observable outputs rather than internal implementation details. 

**Key Principles:**
- ✅ Use `LogCapturer` to verify skip reasons and behavior via logs
- ✅ Use C8 API queries to verify successful migrations
- ✅ Create real-world skip scenarios (e.g., migrate children without parents)
- ❌ Don't access `DbClient` or `IdKeyMapper` in tests
- ❌ Don't manipulate internal database state

**Architecture Enforcement:**
The `ArchitectureTest` class automatically enforces code quality and testing best practices:
- Prevents access to internal implementation (`..impl..` package) from tests
- Enforces visibility rules (no private methods/fields/constructors in production code)
- Ensures proper package organization and naming conventions
- Validates logging patterns and test structure

**Documentation:**
- 📖 **[docs/TESTING_GUIDELINES.md](docs/TESTING_GUIDELINES.md)** - Comprehensive testing guide with examples
- 📋 **[docs/CODE_REVIEW_CHECKLIST.md](docs/CODE_REVIEW_CHECKLIST.md)** - Checklist for code reviewers
- 🏛️ **[docs/ARCHITECTURE_RULES.md](docs/ARCHITECTURE_RULES.md)** - Enforced architectural constraints
- 🧪 **ArchitectureTest.java** - Automated enforcement of rules

**Example:**
```java
@Test
void shouldSkipInstanceWhenDefinitionMissing() {
    // given: real-world skip scenario - no C8 deployment
    deployer.deployCamunda7Process("process.bpmn");
    var instance = runtimeService.startProcessInstanceByKey("processId");
    
    // when
    runtimeMigrator.start();
    
    // then: verify via observable outputs
    logs.assertContains(formatMessage(SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR, 
        instance.getId(), "No C8 deployment found"));
    assertThatProcessInstanceCountIsEqualTo(0);
}
```

### Development Environment Setup

1. **Install prerequisites**:
   - Java 21+
   - Maven 3.6+
   - Docker (for testing with different databases)

2. **Set up IDE** (IntelliJ IDEA/Eclipse):
   - Import as Maven project
   - Configure Java 21 as project SDK
   - Install Spring Boot plugin (recommended)

3. **Local development database**:
   ```bash
   # Start PostgreSQL with Docker
   docker run --name postgres-dev \
     -e POSTGRES_DB=camunda7 \
     -e POSTGRES_USER=camunda \
     -e POSTGRES_PASSWORD=camunda \
     -p 5432:5432 -d postgres:18

   # Or use MySQL
   docker run --name mysql-dev \
     -e MYSQL_DATABASE=camunda7 \
     -e MYSQL_USER=camunda \
     -e MYSQL_PASSWORD=camunda \
     -e MYSQL_ROOT_PASSWORD=root \
     -p 3306:3306 -d mysql:8.0

   # Or use MariaDB
   docker run --name mariadb-dev \
     -e MYSQL_DATABASE=camunda7 \
     -e MYSQL_USER=camunda \
     -e MYSQL_PASSWORD=camunda \
     -e MYSQL_ROOT_PASSWORD=root \
     -p 3306:3306 -d mariadb:11.8
   ```

## Contributing

See the [contribution guidelines](../README.md#contributing).

## License

The source files in this repository are made available under the [Camunda License Version 1.0](../CAMUNDA-LICENSE-1.0.txt).
