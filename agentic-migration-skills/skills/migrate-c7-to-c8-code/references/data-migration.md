# Data Migration

Every instruction in this reference is mandatory. "Never" means MUST NOT. A preference is marked
(SHOULD) and an option is marked (MAY).

Use this reference when the user selects Data. The Data Migrator copies selected runtime, history,
and identity data from Camunda 7 to Camunda 8.

## 1. Confirm the scope and target

The user selects one or more data modes: Runtime, History, and Identity.
The skill asks which modes the user wants when the request does not name them.
The skill uses the Camunda 8 target version selected in Question 2.
The skill does not infer a target version from a Data Migrator release.

Use this compatibility table:

| Camunda 8 target | Data Migrator release series | Modes and limits |
|---|---|---|
| 8.8 | 0.2.x | Runtime. History is experimental and not for production. Identity is unavailable. |
| 8.9 | 0.3.x | Runtime, History, and Identity. |
| 8.10 | 8.10.x | Runtime, History, and Identity. |

If the target version is not in this table, check its official Data Migrator compatibility before
selecting a release. Stop when the compatibility is not documented.
If the user selects Identity for 8.8, explain that the release does not provide it. Ask the user to
select a compatible target or remove Identity from scope.
If the user selects History for 8.8, explain its experimental status and ask the user to confirm
non-production use. Never describe 8.8 History migration as production-supported.
The skill never silently drops a selected mode.

The Data Migrator supports SaaS targets for Runtime only.
History and Identity require a self-managed Camunda 8 target.
History requires relational database storage on the Camunda 8 target.
If the target or storage does not meet these requirements, stop and ask the user to change the
target or scope.

Identity migration copies authorizations and tenants.
It does not copy Camunda 7 users, groups, or memberships that Camunda 7 manages internally.
Unsupported authorizations may be skipped.
The skill explains these limits before the user approves Identity migration.

When the user selects Runtime and History together, explain that an active Camunda 7 instance can
become a new Camunda 8 runtime instance and a separate canceled history record.
The skill asks the user to confirm this result before it runs both modes.

## 2. Check Java before resolving or downloading a release

The Data Migrator requires Java 21 or later.
The Data Migrator documentation does not state an upper Java limit.
The skill follows the Java Runtime Selection procedure in `SKILL.md`.
The skill records the executable path, actual Java major, and preflight result in
`MIGRATION_REPORT.md`.

If Java is missing or below 21, the skill stops the Data phase before it checks release metadata or
downloads an archive.
The skill asks the user to provide a JDK 21 or later.
The skill does not install Java or change global environment settings.
The skill reports the detected version, or `not found`, and the required next action.

## 3. Resolve and verify the published release

The skill uses Maven Central metadata for
`io.camunda:camunda-7-to-8-data-migrator-parent` to find published versions:

`https://repo.maven.apache.org/maven2/io/camunda/camunda-7-to-8-data-migrator-parent/maven-metadata.xml`

The skill selects the highest numeric GA version in the compatible series that has a published
GitHub release and the required distribution archive.
The skill excludes snapshots and prereleases.
The skill does not use a release from another Camunda 8 compatibility series.
The skill does not build, package, or repackage the Data Migrator.

The distribution archive is a GitHub release asset, not the internal migrator JAR.
The skill checks the matching release in
`https://github.com/camunda/camunda-7-to-8-migration-tooling/releases`.
The skill uses only a published, non-draft, non-prerelease release.
The asset name must match `camunda-7-to-8-data-migrator-<release-tag>.tar.gz` or
`camunda-7-to-8-data-migrator-<release-tag>.zip`.
The skill stops if metadata, release tag, compatibility series, or archive does not match.
The skill does not silently use a different release or download source.
If metadata or the release archive is unavailable, the skill stops and asks the user to retry or
select a supported target.

The skill downloads the `.tar.gz` archive on macOS and Linux.
The skill downloads the `.zip` archive on Windows.
The skill verifies a published SHA-256 digest before extraction.
If the release publishes no digest, the skill records that fact and does not claim checksum
verification.

The skill stores the archive at
`.camunda-migration/data-migrator/<release-tag>.<archive-extension>`.
The skill extracts the archive to `.camunda-migration/data-migrator/<release-tag>/`.
The skill extracts into a new, empty, version-specific directory.
If that directory already exists, the skill does not extract over it.
The skill reuses an existing distribution only when its release tag, archive name, and launcher
match.
If the release publishes a digest, the skill verifies it before reusing the distribution.
If the existing distribution does not match, the skill stops and asks the user to select an empty
destination.
Before extraction, the skill rejects absolute paths, `..` path segments, and links that escape the
destination.
The skill never overwrites existing project files.
The skill verifies that the extracted distribution contains `start.sh`, `start.bat`, and
`configuration/application.yml`.
If any required file is missing, the skill stops and reports the invalid archive.

The skill uses the configuration supplied for this migration.
The skill asks the user to configure the extracted `configuration/application.yml`.
The skill confirms that the configuration file exists and contains the required source and target
settings without exposing their values.
If the configuration is missing or invalid, the skill stops and asks the user to provide a valid
local configuration.
The skill does not ask the user to paste credentials into chat.
The skill never records passwords, tokens, or credential values in `MIGRATION_REPORT.md`.
The skill records only a sanitized configuration path.

## 4. Check migration prerequisites and get approval

Before Runtime migration, the skill confirms that Camunda 7 is stopped and Camunda 8 is running.
The skill confirms that the target process models are already converted and deployed.
Each target process model must have a blank start event and an end execution listener of type
`migrator`.
The source database and target platform must be reachable from the Data Migrator host.

Before History or Identity migration, the skill confirms that the target is self-managed and meets
the requirements in Section 1.
The skill confirms the source database and target configuration with the user.
The skill presents the target version, selected release, Java runtime, modes, configuration path,
known limitations, and expected side effects.
The skill runs no migration mode until the user approves this plan.

The skill does not add `--drop-schema` or `--force` unless the user separately approves those
options after reviewing their effect.

## 5. Run only the approved modes

The skill runs the bundled launcher from the extracted distribution directory.
The skill does not run the internal JAR directly.
The launcher loads the distribution's configuration and dependencies.

| Mode | macOS/Linux | Windows |
|---|---|---|
| Runtime | `./start.sh --runtime` | `start.bat --runtime` |
| History | `./start.sh --history` | `start.bat --history` |
| Identity | `./start.sh --identity` | `start.bat --identity` |

The skill passes only the selected mode flags.
For multiple approved modes, the skill passes each selected flag in the order the user approved.
For example, the skill runs `./start.sh --runtime --history --identity` only when the user selected
and approved all three modes.
The skill uses the validated Java environment for the launcher only.

## 6. Verify and report the result

The skill adds or updates a `## Data migration` section in `MIGRATION_REPORT.md`.
The skill records the target version, release tag, archive name, digest result or its absence, Java
executable and major, selected modes, sanitized configuration path, exact command, and exit code in
`MIGRATION_REPORT.md`.
The skill records the results that the Data Migrator reports, including migrated, skipped, and
failed counts when available.
The skill stores raw logs locally and does not copy credential values into the report.
The skill reports every skipped or failed category and asks the user to decide its disposition.
When the selected release documents them, the skill uses `--list-migrated` and `--list-skipped` to
inspect results.
The skill never uses `--retry-skipped` without the user's explicit approval.

A nonzero launcher exit keeps the Data phase incomplete.
Any unreviewed skip or failure keeps the Data phase incomplete.
The skill reports Data migration as complete only after a successful exit and a user-reviewed
disposition for every reported skip or failure.

See the [Data Migrator guide](https://docs.camunda.io/docs/guides/migrating-from-camunda-7/migration-tooling/data-migrator/)
for current installation and migration details.
