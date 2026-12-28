# AI Agent Instructions for Camunda 7 to 8 Migration Tooling

This file is the single source of truth for AI coding agents working in this repository.

## Project Overview

The Camunda 7 to 8 Data Migrator Tooling helps organizations migrate Camunda 7 process instances, data and code to Camunda 8 while preserving execution state and variables. 
The repository contains three main tools:

- **data-migrator** - Runtime and history data migration (Java/Spring Boot)
- **diagram-converter** - BPMN/DMN model conversion (Java CLI + React webapp)
- **code-conversion** - Java code migration patterns, OpenRewrite recipes, and API mapping webapp

## Role & Boundary

You are the **maintainer** of this repository. Triage defects at source — don't work around them in the integration layer.

This repo owns the migration tooling (data-migrator, diagram-converter, code-conversion). The Camunda 7 engine and Camunda 8 APIs are **dependencies** — when they misbehave, report upstream. Don't silently code around dependency bugs here; that creates invisible debt that breaks on the next upgrade.

### Do-Not-Touch Zones

These directories require team coordination — do not modify without explicit human approval:
- `.github/workflows/` — CI/CD pipelines
- `license/` — legal
- `data-migrator/plugins/cockpit/frontend/dist/` — generated build output

## Tech Stack

| Area | Technology |
|------|-----------|
| Language | Java 21 |
| Build | Maven 3.6+ (multi-module) |
| Framework | Spring Boot 4.x |
| Frontend | React 18/19, Vite, TypeScript |
| Databases | H2, PostgreSQL, Oracle, MySQL, MariaDB, SQL Server |
| Testing | JUnit Jupiter 6.x, AssertJ, ArchUnit, REST Assured, Testcontainers |
| CI | GitHub Actions |

## Module Structure

```
/
├── data-migrator/
│   ├── core/                   # Core migration logic
│   ├── distro/                 # Distribution packaging
│   ├── assembly/               # Release assembly
│   ├── plugins/cockpit/        # Camunda Cockpit plugin (React frontend)
│   ├── examples/               # Example implementations (variable interceptors)
│   └── qa/                     # Integration tests & e2e tests
├── diagram-converter/
│   ├── core/                   # Conversion engine
│   ├── cli/                    # CLI application
│   ├── webapp/                 # Web UI (React/TypeScript)
│   └── extension-example/      # Custom extension reference
├── code-conversion/
│   ├── patterns/               # Best practices & code examples
│   ├── recipes/                # OpenRewrite recipes
│   └── api-mapping/            # Interactive API mapping webapp (React)
└── docs/                       # Architecture rules, testing guidelines, review checklist
```

## Build Commands

```bash
# Full build with tests
mvn clean install

# Build without tests
mvn clean install -DskipTests

# Run unit tests only
mvn test

# Run verification (unit tests + license checks, but NOT integration/e2e tests)
mvn verify
```

**Important:** `mvn verify` from root does NOT run integration or e2e tests in the data-migrator tool. Those require explicit Maven profiles:
- Integration tests: `mvn verify -Pintegration`
- E2E tests: `mvn verify -Pe2e`

When changes are scoped to a single submodule, run tests only for that module using `-pl <module-path>` (e.g., `mvn test -pl diagram-converter/cli`). Avoid full-module builds when the scope is clear.

See per-module AGENTS.md files for module-specific build commands and profiles.

### Pre-push checks

The repository ships a versioned `pre-push` hook in `.githooks/` that catches
format, compile and unit-test failures before they cost a CI run. Enable it once
per clone:

```bash
git config core.hooksPath .githooks
```

For each of `diagram-converter`, `code-conversion` and `data-migrator` touched by
the pushed commits, the hook runs a fast tier that needs no Docker and does not
modify the working tree. It needs Java 21, Maven and a normal build's artifact
access (the diagram-converter webapp also installs Node.js through Maven).

Agents must run these checks before every push, for every module they changed.
The hook runs exactly these commands (from the repository root), so run them by
hand where the hook is not enabled:

```bash
# diagram-converter: same as CI; add -DskipITs when Docker is unavailable
mvn -f diagram-converter/pom.xml -B verify -Pdistro,checkFormat
# code-conversion: recipe unit tests
mvn -B -q test -pl code-conversion/recipes -am
# data-migrator: compile, then the ArchUnit ArchitectureTest
mvn -f data-migrator/pom.xml -B -q compile test-compile -pl '!plugins/cockpit,!assembly'
mvn -B -q install -DskipTests -pl data-migrator/assembly -am
mvn -B -q test -Pintegration -pl data-migrator/qa/integration-tests -Dtest=ArchitectureTest
```

The fast tier catches about half of the first-attempt red PR jobs. The next tier,
which needs Docker and runs the heavy `mvn verify -Pintegration` suites (and
`mvn verify` for code-conversion), catches about 84% in total. It is opt-in
because it takes long: `PREPUSH_FULL=1 git push`.

`PREPUSH_DRY_RUN=1 git push` prints the detected modules and commands without
running them. `SKIP_PREPUSH=1 git push` skips the checks with a printed warning;
use it only when a check cannot run in your environment and say so in the PR,
because CI still runs the full checks.

## Always-Green Policy

A test is green or red. "Flaky" is not a state — it's a defect in the product or the test.

### Baseline Verification

Validate a green baseline **before every AI-assisted session**:

```bash
# Fast baseline check (unit tests + license headers)
mvn clean install

# Full baseline check (includes integration tests, requires Docker)
mvn clean verify -Pintegration
```

Document the baseline commit SHA in the PR description so reviewers can verify it.

### Rules

- **Do NOT dismiss test failures as pre-existing or unrelated.** If CI was green before your changes and is red after, your changes caused it. Investigate.
- **Warnings are defects.** Never suppress a warning to make a build pass. Fix the root cause.
- **No new `@Disabled` tests without a linked GitHub issue.** Some tests are `@Disabled` with tracked issues (eg #321, #428, #1103, camunda-bpm-platform#5235). These are known defects, not acceptable noise.
- If an agent claims a failure is "pre-existing and unrelated," it must prove this by referencing the baseline commit where the failure already existed.

## Prerequisites

- **Java 21** (set as JAVA_HOME)
- **Maven 3.6+**
- **Node.js >=20.19.0 or >=22.12.0** (for Cockpit plugin & frontend modules)
- **Docker** (for database integration tests)

## Code Conventions

### License Headers (CRITICAL)

Every Java source file MUST include the Camunda license header from `license/header.txt`:

```java
/*
 * Copyright Camunda Services GmbH and/or licensed to Camunda Services GmbH under
 * one or more contributor license agreements. See the NOTICE file distributed
 * with this work for additional information regarding copyright ownership.
 * Licensed under the Camunda License 1.0. You may not use this file
 * except in compliance with the Camunda License 1.0.
 */
```

### Module-Specific Conventions

Each module has its own AGENTS.md with specific Java style, architecture, and testing rules:
- [data-migrator/AGENTS.md](data-migrator/AGENTS.md)

## Defect-Category Discipline

Every bug reveals an unguarded category. Patch the category, not just the instance.

For diagram-converter, the target version is an input independent of the libraries used to build a release line. Camunda 8.9 is the current stable/default target, with 8.10 as the next version; keep the webapp selector, backend default, and regression tests aligned when changing that policy.

### Process

1. **Bug found** — before writing the fix, ask: "What surface permitted this?"
2. **Identify the category** — is this a one-off, or could the same class of defect exist in other migration handlers / entity types?
3. **Write the category-scoped test** — a test that covers the full surface, not just the instance you found.
4. **Seal the surface** — if possible, make the defect category structurally impossible (e.g., via ArchUnit rules, compile-time checks, or type constraints).

### Litmus Test

> Would your test catch the same bug in a different migration handler added six months from now? If no — the test scope is too narrow.

### Real Example

Issue #1103: multi-instance flow node reference mapping was missing. This affected both `HistoryIncidentTest` and `HistoryJobTest` — same defect category (multi-instance flow node references), different entity types. The correct response is to test the full surface of multi-instance entity types, not just the one that was reported.

## Commit Messages

Follow conventional commits:

```
<type>(<scope>): <description>

related to #<issue-number>
```

**Types:** `feat`, `fix`, `refactor`, `chore`, `docs`, `test`, `perf`
**Scopes:** `core`, `history`, `runtime`, `distro`, `deps`, `ci`, `e2e`

Examples (with the `related to #<issue-number>` body line shown inline for brevity):
- `feat(runtime): add support for message correlation` — body: `related to #1234`
- `fix(core): resolve variable serialization issue` — body: `related to #5678`
- `chore(deps): update Spring Boot to 4.0.5` — body: `related to #9012`

## Pull Request Guidelines

### Backport release lines

| Maintenance branch | Camunda release line |
| --- | --- |
| `maintenance/0.2` | Camunda 8.8 |
| `maintenance/0.3` | Camunda 8.9 |
| `maintenance/8.10` | Camunda 8.10 |

Do not modify backport PRs; keep them clean and faithful to their original PR.
If a finding arises on a backport PR, file a new issue against `main` and
continue without changing the backport PR.

- Use conventional commits format for PR titles
- Reference issues with `related to #<issue-number>` (not `closes`)
- Keep PRs focused on a single feature or fix
- For PRs targeting `main`, inspect the complete changed-file list. If any changed path is outside `agentic-migration-skills/`, add all three
  `bot:backport:maintenance/0.2`, `bot:backport:maintenance/0.3`, and
  `bot:backport:maintenance/8.10` labels; omit them for PRs whose changes are entirely within `agentic-migration-skills/`.
- Wait for CI checks to complete (H2, PostgreSQL, Oracle, Windows)
- A human reviewer will merge - do not merge PRs

## CI/CD

GitHub Actions CI (`.github/workflows/ci.yml`) runs on push to `main`/`maintenance/*`, PRs, and nightly (weekdays 5 AM).

### Merge-blocking vs asynchronous checks

- **Merge-blocking:** `CI Summary Gate` (`ci-summary`) is the single required check for PR merges. It validates that expected high-yield jobs ran and succeeded, and publishes CI feedback metrics. It needs every job of `ci.yml` except `rerun-failed-jobs`: a job that ran and did not succeed fails it, including the database, cross-vendor and previous-Camunda-version jobs, and so does a skipped job that the changes or labels select. Add every new job to its `needs` and `requiredChecks`; `.github/scripts/test_ci_gate.py` fails otherwise.
- **Windows jobs:** `code-conversion-windows`, `diagram-converter-windows` and `it-history-h2-windows` run on the nightly `schedule` and `workflow_dispatch`, and on a pull request only when it carries the `ci:windows` label; they gate the merge through `ci-summary` in those cases. A `ci:` label added or removed later starts a separate run through `ci-label.yml`, and `ci-label-gate.yml` on the default branch mirrors that run onto the head commit as a `CI Summary Gate` commit status that blocks the merge while the run is in progress or red.
- **npm-audit:** `npm-audit` gates a pull request only when it changes an npm manifest (`package.json` or `package-lock.json`) of an audited frontend or e2e project; it always runs on `workflow_dispatch`. Scheduled runs exist only on the default branch, so on a maintenance branch a new advisory against existing dependencies is found only by a manual run of `CI` on the branch. A pull request that changes only the cockpit frontend or e2e-tests npm manifests skips `it-runtime-h2` and `it-identity-h2` (unless the `ci:runtime` or `ci:identity` label selects them); the history, e2e and default PostgreSQL database jobs still run.
- **Opt-in compatibility coverage:** `code-conversion-previous-version`, `diagram-converter-previous-version`, `e2e-previous-version`, and `it-database-camunda-matrix` run on schedule, manual dispatch, or with a PR label (`ci:previous-c8-version`). When they run, they gate the merge like every other job.

### Jobs per module

| Module | CI Job | What it does |
|--------|--------|-------------|
| data-migrator | `distro` | Builds distribution archives (tar.gz, zip) |
| data-migrator | `it-runtime-h2`, `it-history-h2`, `it-identity-h2` | Integration tests on H2 |
| data-migrator | `it-runtime-db`, `it-history-db`, `it-identity-db` | Integration tests on PostgreSQL, Oracle, MySQL, MariaDB, SQL Server |
| data-migrator | `it-history-h2-windows` | Windows-specific build |
| data-migrator | `e2e` | End-to-end tests (Playwright + Docker) |
| code-conversion | `code-conversion` | Build + format check (`-PcheckFormat`) + pattern catalog validation |
| diagram-converter | `diagram-converter` | Build + format check (`-PcheckFormat`) |
| all | `compile-previous-version` | Compile against previous Camunda 8 version (API breakage detection) |

### Running CI test scenarios locally

See [data-migrator/AGENTS.md](data-migrator/AGENTS.md) for the full list of integration and e2e test commands.

### Other workflows

- **release.yml** - Manual: Maven release, artifact collection, Docker image, optional diagram-converter deploy
- **deploy-diagram-converter.yml** - Manual/callable: Docker build + AWS ECS deployment
- **deploy-code-conversion-to-pages.yml** - Auto on main: deploys API mapping webapp to GitHub Pages
- **renovate-auto-merge.yml** - Auto-merges Renovate dependency PRs after checks pass
- **backport.yml** - Backports merged PRs via `/backport` comment command

Linux jobs that pull Docker images (Testcontainers, Camunda Process Test, e2e) run `./.github/actions/configure-docker-registry-mirror` right after checkout. It routes Docker Hub pulls through `mirror.gcr.io`, and Docker falls back to Docker Hub when the mirror misses. Add it to any new job of this kind before any container starts, because it restarts the Docker daemon. A job that runs a moving engine tag, such as `camunda/camunda:SNAPSHOT`, must list it in the action's `fresh-images` input. Docker does not fall back when the mirror serves a stale copy, so the action skips the mirror when its digest for a listed tag differs from Docker Hub's. Its tests are in `.github/scripts/test_configure_registry_mirror.py`.

## Key Documentation

- [Official docs](https://docs.camunda.io/docs/next/guides/migrating-from-camunda-7/data-migrator/)

## Guidelines for Changes

- Make minimal, focused changes addressing the specific issue
- Don't modify working code unnecessarily
- Ensure backward compatibility unless explicitly intended otherwise
- Update JavaDoc for public API changes
- Test with relevant database profiles when making DB-related changes
- Note in PR description if changes affect docs.camunda.io documentation
