This is a distribution of

       Camunda 7 to 8 Data Migrator v${project.version}

visit
       https://github.com/camunda/camunda-7-to-8-migration-tooling/blob/main/README.md

==================

Usage

Before running the migrator, some setup steps are required for both Camunda 7 and Camunda 8. Please refer to the [project README](https://github.com/camunda/camunda-7-to-8-migration-tooling/blob/main/data-migrator/README.md) for details.
To run the Data Migrator:

1. Adjust `./configuration/application.yml`  
   - The `c7` config should point to your Camunda 7 database  
   - The `camunda.client` section should point to your Camunda 8 cluster for runtime migration  
   - The `c8` RDBMS config is only required when running with `--history` (for history migration)

2. Optional: drop your migrated Camunda 8 resources (BPMN, DMN, forms) into `./configuration/resources`  
   to deploy them automatically on every start. See "Auto-deployment" below.

3. Execute the `start` script:  
   - `start.bat` for Windows  
   - `start.sh` for Linux/macOS

Auto-deployment

- All files in `./configuration/resources` (including subfolders) are deployed to Camunda 8
  in a single deployment before any migration runs. Unchanged files do not create new versions.
- If any file is rejected by Camunda 8, the deployment fails and the migrator stops.
  Only put deployable Camunda 8 resources into the folder.
- Hidden files are ignored (on Linux/macOS: names starting with a dot; on Windows: files with
  the hidden attribute).
- Multi-tenancy is not supported: resources are deployed to the default tenant. If you use
  multi-tenancy, deploy your resources manually and leave the folder empty.
- Do not delete the `./configuration/resources` folder; the migrator fails to start without it.
  Leave it empty to skip the auto-deployment.
- Auto-deployment does not add the `migrator` execution listener that runtime migration requires.
  Convert your models with the Diagram Converter with the data migration execution listener
  enabled (disabled by default; CLI flag `--add-data-migration-execution-listener`).

Options

- `--help` – Show this help message
- `--runtime` – Migrate runtime data
- `--history` – Migrate history data
- `--identity` – Migrate identity data
- `--list-skipped` – List previously skipped data
- `--list-migrated` – List migrated entities (C7 ID -> C8 Key)
- `--retry-skipped` – Only retry the migration of previously skipped data
- `--drop-schema` – If migration was successful, drop the migrator schema on shutdown
- `--force` – Force the dropping of the migrator schema in all cases, to be used in combination with --drop-schema (warning: this can lead to data loss)

==================

Contents:

  /
      Contains two start scripts: one for Windows (`.bat`) and one for Linux/macOS (`.sh`).

  internal/
      Contains the Java application.

  configuration/
      Contains all configuration resources, including `application.yml`, and the `resources/`
      folder for Camunda 8 resources that are deployed automatically on start.

  userlib/
      Add custom database drivers, plugins, or other extensions here.

  logs/
      Created during run time and contains the log outputs

==================

      Camunda 7 to 8 Data Migrator v${project.version}

=================
