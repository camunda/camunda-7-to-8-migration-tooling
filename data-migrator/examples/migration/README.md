# Data Migrator Example

This runnable example provisions empty Camunda 7 and Camunda 8 PostgreSQL
databases, creates runtime and history data in Camunda 7, and runs either
migration mode. It is intended for local evaluation, not production use.

## Prerequisites

- Docker with the Compose v2 plugin
- Java 21 and Maven
- `curl` and `jq` on the host

## Build the Data Migrator distribution

From `data-migrator/`, build the distribution:

```bash
mvn clean install -DskipTests
```

By default, Compose uses
`../../assembly/target/camunda-7-to-8-data-migrator-8.11.0-SNAPSHOT.zip`.
Set `MIGRATOR_ARCHIVE` if you built a different version.

## Start the example

From this directory, provision two empty PostgreSQL databases, then start the
Camunda 7 and Camunda 8 services:

```bash
docker compose up -d postgres camunda7 camunda8
```

`sql/01-create-databases.sql` creates the empty `camunda7` and `camunda8`
databases. Camunda 7 creates its engine tables using its schema update scripts;
Camunda 8 creates and updates its RDBMS schema with Liquibase. The databases are
separate so each product owns its schema.

Seed Camunda 7 with two instances of the example process:

```bash
bash ./scripts/seed-c7-data.sh
```

The script deploys the BPMN model and starts:

- `runtime-example`, which remains active at a user task for runtime migration.
- `history-example`, which completes its user task to provide completed runtime
  and history records for history migration.

The supplied Camunda 8 model has the same process and task IDs, and the required
`migrator` execution listener on the start event. The Migrator deploys this model
from `bpmn/c8` before either migration mode runs.

## Run a migration

Run either migration mode from the same directory:

```bash
docker compose run --rm data-migrator --runtime
docker compose run --rm data-migrator --history
```

You can run both commands; each invocation starts a fresh Migrator process. The
Migrator connects to Camunda 7 and Camunda 8 using the connection settings in
`configuration/application.yml`. Camunda 8 authentication credentials in the
example are for local use only.

To inspect service output:

```bash
docker compose logs -f camunda7 camunda8
```

## Reset

The example stores its data in two Compose-managed named volumes:

- `postgres-data` holds the Camunda 7 and Camunda 8 secondary-storage
  databases, including the Migrator's ID-mapping tables.
- `camunda8-data` holds Camunda 8's primary (Zeebe) runtime data.

Both volumes survive `docker compose down` and `docker compose up`, so migrated
runtime instances remain in Camunda 8 and stay consistent with the Migrator's
mappings. Always reset both volumes together. To remove all local data and
start from scratch:

```bash
docker compose down --volumes
```

This deletes the data in both of this example's local Compose volumes.
