# Agentic Migration Skills

[Agent Skills](https://agentskills.io/) for migrating Camunda 7 projects to Camunda 8. The skill
inventories Camunda 7 process and decision tests during Step 2. It covers Java and Spring code,
process-test migration to Camunda Process Test (CPT), BPMN/DMN models, project documentation, and
migration-readiness checks for CI. When requested, it resolves and runs the compatible published
Data Migrator for runtime, history, and identity data. It uses platform-agnostic instructions for
compatible agents on Windows, macOS, and Linux.

## Install

### Claude Code

```bash
claude plugin marketplace add camunda/camunda-7-to-8-migration-tooling
claude plugin install camunda-migration
```

### GitHub Copilot CLI

```bash
copilot plugin marketplace add camunda/camunda-7-to-8-migration-tooling
copilot plugin install camunda-migration@camunda-migration
```

### All other agents

Use [`gh skill install`](https://cli.github.com/manual/gh_skill_install) (GitHub CLI 2.90+) — see [install commands for 22 agents](#install-commands-for-other-agents) at the bottom of this file.

### Manual installation

Copy the skill directory into your agent's skills directory:

| Scope | Path |
|---|---|
| Project | `.aws/atx/skills/migrate-c7-to-c8-code` (AWS Transform CLI v2+) |
| Project | `.agents/skills/migrate-c7-to-c8-code` (AWS Transform CLI v2+, Copilot, Cursor, Codex, Gemini CLI, Cline, and others) |
| Project | `.github/skills/migrate-c7-to-c8-code` (GitHub Copilot) |
| Project | `.claude/skills/migrate-c7-to-c8-code` (Claude Code) |
| User | `~/.aws/atx/skills/migrate-c7-to-c8-code` (AWS Transform CLI v2+) |
| User | `~/.copilot/skills/migrate-c7-to-c8-code` (GitHub Copilot) |
| User | `~/.claude/skills/migrate-c7-to-c8-code` (Claude Code) |
| User | `~/.agents/skills/migrate-c7-to-c8-code` (AWS Transform CLI v2+, generic fallback) |

Check your agent's documentation for its exact skills directory.

### AWS Transform custom

[AWS Transform custom](https://docs.aws.amazon.com/transform/latest/userguide/custom.html) CLI v2+
discovers the skill as a [client-side skill](https://docs.aws.amazon.com/transform/latest/userguide/custom-workflows.html#custom-client-side-skills)
in the AWS Transform paths above. It loads project paths only when it has a code repository path.
To run the skill as a transformation definition, use `skills/migrate-c7-to-c8-code/` as the source,
not this package root. A definition contains only `SKILL.md` and optional `references/` and
`scripts/` directories. Execution needs a Git repository. See the
[command reference](https://docs.aws.amazon.com/transform/latest/userguide/custom-command-reference.html)
for current flags.

```bash
# From this repository's root. save-draft returns the draft version. Drafts expire after 30 days.
atx custom def save-draft -n camunda-7-to-camunda-8-migration \
  --description "Migrate Camunda 7 projects to Camunda 8" \
  --sd agentic-migration-skills/skills/migrate-c7-to-c8-code/
# Test the draft on a Camunda 7 Git repository, then publish the tested version to the registry.
atx custom def exec -n camunda-7-to-camunda-8-migration --tv <draft-version> \
  -p /path/to/camunda-7-project -c "<build-command>"
atx custom def publish -n camunda-7-to-camunda-8-migration --tv <draft-version>
```

Run the draft interactively while scope or migration decisions need input. A `--non-interactive`
(`-x`) run needs every decision in the request or configuration, including acceptance of any
default. Otherwise, the skill stops before dependent changes and records the missing choices as
open items. Until the project root is confirmed, it reports them only in its response.
`--trust-all-tools` (`-t`) approves tool requests, not migration decisions.

For dashboard campaign reporting, run the command that the AWS Transform web application generates,
with its campaign and repository arguments. The
[setup guide](https://docs.aws.amazon.com/transform/latest/userguide/custom-get-started.html#custom-web-application)
states that this command logs execution results to the web application. Do not assume that a draft
test run reports to a campaign.

At the end of a run, the skill reports changed files and added and deleted lines per asset type. It
measures them with Git from the clean starting commit, or marks them unavailable instead of
estimating. It shows them in the `atx` conversation and in `MIGRATION_REPORT.md`. These counts are
local run data, not AWS dashboard metrics. AWS documents no result schema or CLI option to submit
them.

The skill records validation evidence for each migrated module, model, and executable process. Its
Python recorder runs each command and saves its arguments, exit code, and output. The gate checks
that required results cover the confirmed scope, including model lint, safe deployment, process
paths, and repeating timer preflights. It writes a machine-readable summary and a `READY` or
`NOT READY` block in `MIGRATION_REPORT.md`. A failed, blocked, or missing check prevents `READY`.
Manual reviews remain explicit. The gate cannot verify the meaning of an arbitrary command or
review note. See the [validation evidence procedure](skills/migrate-c7-to-c8-code/references/validation-evidence.md).
A complete migration also needs a `ready` project-readiness verdict for documentation and CI checks.

## Use

From your Camunda 7 project directory:

```
/camunda-migration:migrate-c7-to-c8-code
```

The skill asks whether to migrate **code**, **models**, **Data**, or any combination. For Data, the
user selects runtime, history, and/or identity modes.

Camunda 8.10 is the latest stable version and the default target. Camunda 8.9 and 8.8
remain available as earlier target choices.

### Scope and modes

The skill separates assessment, model analysis, model conversion, data migration, and complete
migration.

| Goal | Select or ask for | Result |
|---|---|---|
| Inventory a Camunda 7 project | **Assessment only** | The skill inventories code and tests, models, project documentation, and CI workflows. It writes `MIGRATION_REPORT.md`. It leaves all other project files, including source, models, documentation, and CI, unchanged. |
| Analyze BPMN/DMN models | **Models only**, **Diagram Converter CLI** or **Agentic AI**, then **Analyze-only** | The skill reports gaps without editing source models. The CLI uses `--check`. Agentic AI uses a read-only pass. |
| Convert BPMN/DMN models | **Models only** | Select the Diagram Converter CLI (recommended), Agentic AI, or Online Converter. Each path preserves source models and produces reviewable converted copies. |
| Migrate Java/Spring code | **Code only** | The skill uses a pattern-guided AI-first approach, or a recipe-assisted OpenRewrite + AI approach. |
| Migrate code and models | **Code + models** | The skill converts models, migrates code, then cross-checks their integration. |
| Migrate runtime, history, or identity data | **Data only**, or add **Data** to Code and/or Models | The skill checks Java 21+, resolves the compatible published Data Migrator, and runs only approved modes. |

Analyze-only is available only with **Models only** and the Diagram Converter CLI or Agentic AI.
Select **Assessment only** to inspect code and models without editing source code or models.
Assessment-only and analyze-only runs write `MIGRATION_REPORT.md` but do not edit any other project files.
Every assessment also inventories project documentation and existing CI workflows.
Code or Models migrations update only approved in-scope documentation and assess project readiness.
A Data-only run does not require local Java source or BPMN/DMN files. It reports Data migration
separately and does not claim overall code/model readiness.

The Diagram Converter CLI needs Java 21 or later, with no upper bound.
Issue #2424 records a successful release 0.3.6 conversion under Java 26.
OpenRewrite uses a separate Java 21-25 range for code recipes.
M1 and E1 use the CLI range, not OpenRewrite's Java 25 maximum.
The JSON report option requires CLI release 0.3.7 or later.
Release 0.3.6 does not support `--json`. See the
[Diagram Converter guide](https://docs.camunda.io/docs/guides/migrating-from-camunda-7/migration-tooling/diagram-converter/)
for its installation and CLI options.

The Data Migrator requires Java 21 or later. Runtime migration supports SaaS targets. History and
Identity require a self-managed target, and History requires relational database storage. The skill
checks the selected target and release before downloading the published archive. It does not rebuild
or repackage the Data Migrator. See the
[Data migration reference](skills/migrate-c7-to-c8-code/references/data-migration.md) and the
[Data Migrator guide](https://docs.camunda.io/docs/guides/migrating-from-camunda-7/migration-tooling/data-migrator/).

### Process tests

The skill migrates tests that run a BPMN process or DMN decision on the Camunda 7 engine with a
framework or approach that existed for Camunda 7. For Camunda 8.9 or later, the skill migrates
eligible tests to Camunda Process Test (CPT).

Supported tests include:

- `camunda-bpm-assert` and engine test support such as `ProcessEngineRule`,
  `ProcessEngineExtension`, and `@Deployment`.
- Spring Boot and Spring process tests.
- DMN decision tests.
- Process-test mocks from `camunda-platform-7-mockito` and `Mocks`.
- `camunda-platform-scenario` tests.
- Tests that call a running Camunda 7 engine.

The skill also checks coverage parity for `camunda-process-test-coverage`.
With code migration, the skill handles unit tests that do not run the Camunda 7 engine, such as
delegate or worker unit tests, as ordinary code.
Engine-backed Cucumber, JGiven, and Arquillian tests receive **Report only** handling for manual
migration. CMMN tests also receive **Report only** handling.

Test migration needs Camunda 8.9 or later. For a Camunda 8.8 target, the skill lists these tests as
**Report only**.

The skill asks **Question 8: Test Execution** after the Test Inventory only for **Code only** or
**Code + models** with code approach A or B and a target of Camunda 8.9 or later.
At least one test in the Test Inventory must have **Migrate**, **Migrate to CPT**, or
**Migrate (lower priority)** handling.
The question shows test counts by kind and **Report only** tests with their reasons.
It also shows module test commands from project documentation and the CI inventory, plus whether
`docker info` succeeds.
For an unattended run, explicitly select **Run tests** or **Migrate tests only** in the request
or execution configuration. The skill also offers an early choice when it detects test candidates
and the user has limited time for questions. The skill still inventories every test and shows the
results after Step 2. It asks Question 8 only if no earlier choice applies.
The phrase "fully autonomous" does not authorize either test mode.

| Option | What happens |
|---|---|
| **Run tests (recommended)** | The skill runs the Camunda 7 baseline before migration changes any files. It migrates the tests and runs the CPT tests. The safeguards check test parity, test freeze, mock boundaries, repeat runs, and process coverage. The `MIGRATION_REPORT.md` Test Parity table records the comparison. The validation gate reports `READY` or `NOT READY`. |
| **Migrate tests only** | The skill migrates the tests and compiles their test sources. It runs no test suites. Test-source compilation is the only test check. The Camunda 7 baseline, CPT tests, and Step 4 process-scenario runs are skipped. `MIGRATION_REPORT.md` marks test verification as not verified and provides a verification plan. The validation gate reports `NOT READY`. |

By default, CPT starts the Camunda 8 runtime in Docker through Testcontainers. You can configure CPT
to use a dedicated local Camunda 8 test runtime in remote mode. CPT deletes runtime data between
tests, so do not use a shared or production runtime.
For Docker-based suites, the validation gate runs a mapped CPT method before the full repeat run.
This catches Java Docker-client incompatibilities that `docker info` alone cannot detect.

### Code + models walkthrough

Use this workflow to move a Camunda 7 project with Java code and BPMN/DMN models toward Camunda 8:

1. Start the skill in the project directory. Choose **Code + models** and select the target Camunda 8 version.
2. Review the code, model, and Test Inventory. Select a code path based on the code shape and model capability.
3. If the skill asks **Question 8**, choose **Run tests** or **Migrate tests only**.
4. Select **Diagram Converter CLI + AI** when a Java 21+ runtime is available, regardless of the
   code-phase runtime. Otherwise, select **Agentic AI** or **Online Converter**.
5. The selected local model path writes converted copies. The CLI path checks Java and downloads the converter first.
6. For the Online Converter, upload the diagrams, download the converted copies, and bring them back to the project.
7. After converted model copies are available, the skill applies the selected code path, resolves
   remaining code work, and cross-checks the code with the models.
8. Review `MIGRATION_REPORT.md` and resolve findings that need a decision.
   Update approved in-scope project instructions.
   Run the recorded readiness checks.

### Model recommendation

The skill recommends a model built for complex reasoning. Example identifiers are `claude-sonnet-*`, `claude-opus-*`, `gpt-5.6-luna`, `gpt-5.6-terra`, and `gpt-5.6-sol`. These are routing hints, not a benchmark. At activation the skill warns you about a lightweight or unverified model. You can then switch models or continue with extra review. The skill never changes the model, and it never claims to have changed it.

**Code migration:**

| Approach | What it does |
|----------|-------------|
| **AI only (AI-first)** *(recommended with a capable coding model)* | The skill applies the pattern catalog directly to the source. Use it for semantic, mixed, or complex Java code. Model quality affects the result. |
| **OpenRewrite + AI** | Runs recipes for repeated, supported syntax transformations, then AI cleans and reviews the generated code. Expect scaffolding, TODOs, and cleanup. |
| **Assessment only** | Scans the codebase and reports the files, the complexity, and an effort estimate. No code changes |

Compare the code paths on representative classes when practical. Recipes help with repeated,
well-supported syntactic changes. They can hurt by adding cleanup for semantic or mixed
delegate/client code.
They do not decide domain behavior, eventual consistency, transaction boundaries, or architecture.
Review and validation remain mandatory for both migration paths.

For code migrations with custom Camunda 7 incident notifications, the skill asks the project to
approve a Camunda 8 integration or explicitly waive the alerts. It verifies approved notifications
before claiming parity, separately from compilation, worker registration, and incident visibility.

**Model migration (BPMN/DMN):**

| Approach | What it does |
|----------|-------------|
| **[Diagram Converter CLI](https://docs.camunda.io/docs/guides/migrating-from-camunda-7/migration-tooling/diagram-converter/)** *(recommended)* | Downloads the official converter CLI from GitHub releases. Runs it locally against your diagrams, for your Camunda 8 version. Produces converted files plus JSON/XLSX reports. Needs Java 21 or later, including Java 26. |
| **Agentic AI** | AI rewrites the BPMN/DMN XML directly. Use it when Java 21 is unavailable, or when you want to review every change |
| **Online converter** | Opt out to the hosted [diagram-converter.camunda.io](https://diagram-converter.camunda.io/). No local Java needed |

After an M2 rewrite, the skill checks each source/converted pair for dynamic FEEL values without `=`.
It also checks for leftover BPMN expression-language attributes and flags unsupported condition
languages for manual redesign.

For Camunda 7 Generated Task Forms (`camunda:formData`/`formField` and legacy `formProperty`), the
Diagram Converter leaves a manual finding on purpose. The skill reads the original BPMN metadata and
generates deterministic standard Camunda 8 `.form` files. It presents every semantic gap for your
review, and it links and deploys only the forms you accept.
Every other Camunda 7 form type is *referenced* rather than defined on the element. The skill reads
each `camunda:formKey` from the original BPMN and classifies it as embedded HTML/JavaScript, a
Camunda Form, an external or custom application, or a runtime expression. It classifies each
`camunda:formRef` as a Camunda Form reference. It inventories every affected user task and start
event, including the process-level none start events that had no form at all. It then asks one
decision per integration group inside each category. It relinks a Camunda Form by form id. For every
other category it offers to rebuild the form as a Camunda 8 form, and it generates one only when you
ask. A rebuilt form reproduces the data contract, not the Camunda 7 user interface. The skill never
reports a copied form-key reference as a completed migration.

Before deployment, the skill checks recurring timer starts and duplicate process IDs across the
intended target. It traces start callers and active timer due-date updates, keeping unresolved
behavior blocked rather than claiming the migration is ready.

The skill preserves selected call-activity inputs instead of enabling all-parent propagation.
In Camunda 8.9, children inherit the parent's Business ID independently of process variables.

For agentic model migration targeting Camunda 8.5 and later, every Camunda 7 user task becomes a
Camunda 8 user task by default. This includes form-free tasks. The skill preserves compatible
assignments, schedules, forms, and listeners, records unsupported semantics, and does not create a
legacy user-task job. A job-based replacement requires an explicit user decision.
For targets before Camunda 8.5, the skill does not apply this mapping. It preserves the source
implementation and records that modern user-task support is unavailable.
This model rule complements the code-side user-task migration tracked in #1556.

The agentic model-rewrite path preserves existing BPMN DI for unchanged semantic
IDs. When a source has no BPMN DI, the skill does not create a layout and records
that source provenance in `MIGRATION_REPORT.md`. The
[`fixtures/diagram-interchange`](fixtures/diagram-interchange) fixture checks
both cases.

The [`fixtures/model-lint-readiness`](fixtures/model-lint-readiness) fixture checks the M1 lint path
for a DI-less source, a form-free user task, and a disconnected converted copy.

The [`fixtures/grpc-dependency-alignment`](fixtures/grpc-dependency-alignment) walkthrough checks
BOM resolution, gRPC family alignment, real `CamundaClient` startup, and dependency evidence in
`MIGRATION_REPORT.md`.

If the project root holds no BPMN/DMN model, the skill can offer the Camunda 7 engine REST API as a
source. It asks for a reachable Camunda 7 REST URL and the required authentication, saves the original
definitions, then runs the Diagram Converter locally. While local models exist, it does not offer or
request engine access. REST supports optional Basic authentication. It can fetch all latest BPMN/DMN
definitions or multiple named definitions. Database-only access and OIDC access need a separately
supported extractor.

At run time the skill fetches only the [pattern-catalog files required by the code
inventory](skills/migrate-c7-to-c8-code/references/pattern-catalog-sources.md), with `ALL_IN_ONE.md`
as a fallback. It also fetches the diagram-converter docs and resolves the latest Diagram Converter
CLI release automatically. It checks the selected JAR against source start listeners, verifies
`@Deployment` entries in the packaged application, and blocks model readiness until every converted
model deploys to the declared target. It describes what the agent must inspect, download, and run,
instead of prescribing one shell dialect.

## Structure

```
plugin.json                                ← Copilot CLI plugin manifest
skills/
└── migrate-c7-to-c8-code/
    ├── SKILL.md                           ← skill definition (agentskills.io format)
    ├── references/                        ← procedures loaded on demand
    └── scripts/                           ← validation recorder and gate
fixtures/                                  ← sample projects and executable regression walkthroughs
```

The `fixtures/user-tasks` walkthrough covers a message-start process with a
form-free user task and a user task carrying assignment and form metadata.
The `fixtures/validation-evidence` tests preserve a nine-module, ten-model report that claimed
readiness despite failed and missing checks. They generate synthetic logs in a temporary directory
and test command capture, run isolation, process coverage, and timer safety. The regressions also
cover JUnit baselines, test parity, frozen tests, repeat runs, mock approvals, and coverage drops.
The [`fixtures/cpt-runtime-preflight`](fixtures/cpt-runtime-preflight) tests check the early test
choice and the Docker-dependent CPT runtime gate. They reject skipped and unrelated JUnit methods,
and they classify an incompatible Java Docker client without treating the daemon as unavailable.
The `fixtures/validation-evidence/live-timer-fixture/` Maven reactor combines the two-module
`Sample` deployment case with an
already-active timer that receives two date updates through fresh child process instances on a
disposable Camunda 8.9.21 target. Run it
with Java 21 and Docker:
`python3 agentic-migration-skills/fixtures/validation-evidence/run_live_timer_fixture.py`.
The `fixtures/spring-boot-maven-wiring` walkthrough checks BPMN and DMN deployment patterns
against the executable JAR. The `fixtures/start-event-listener-artifact` walkthrough checks a
selected converter JAR against start-listener findings and a no-listener control.
The `fixtures/java-runtime-compatibility` fixture checks phase-specific Java requirements and CLI
error attribution. The start-event listener fixture can run the released CLI on Java 21 and a newer
JDK when both runtimes are available.
The `fixtures/data-migrator-artifact` regression checks target-compatible release resolution, the
Java 21 preflight, selected modes, and use of the bundled launcher. Run it with
`python3 agentic-migration-skills/fixtures/data-migrator-artifact/test_data_migrator_guidance.py`.
The `fixtures/spring-boot-web-topology` walkthrough checks an application on
port `8081` while its Camunda 8 cluster uses port `8080`. It tests application
health, process start through an application endpoint, and the absence of the
old Camunda 7 Engine REST route.
The `fixtures/conditional-events` walkthrough covers M2 conditional-event IDs,
BPMN DI preservation, and a Camunda 8.9+ runtime check.
The `skills/migrate-c7-to-c8-code/references/project-readiness.md` guide covers
project documentation, CI checks, and readiness reporting.
The `fixtures/project-readiness` walkthrough checks in-scope documentation,
retained C7-only examples, and CI readiness gaps.
The `fixtures/delegate-transaction-boundaries` path test checks C7
`camunda:asyncAfter` boundaries before a JavaDelegate.
The `fixtures/worker-input-bindings` fixture tests explicit single-variable
bindings and complete-map access without retained Java parameter names.
The `fixtures/c7-process-tests` fixture inventories JUnit 3/4/5, Spring Boot,
DMN, scenario, and remote-engine tests, then checks their CPT migration and
walkthrough reports.

The [`fixtures/dmn-decision-tests`](fixtures/dmn-decision-tests) walkthrough pairs standalone
Camunda 7 DMN tests and `DecisionService` tests with CPT 8.9 equivalents. It covers output shapes,
nullable inputs, a required DRD decision, no-match behavior, and hit-policy failures.

The [`fixtures/process-test-migration`](fixtures/process-test-migration) walkthrough compares
Camunda 7 engine-backed JUnit 3, JUnit 4, and JUnit 5 tests with CPT 8.9. It checks converted-only
deployments, JUnit 3 lifecycle callbacks, and a retained JUnit 4 test.

The [`fixtures/process-test-mocks`](fixtures/process-test-mocks) fixture checks that the skill
preserves collaborator, delegate, listener, and called-process mock boundaries. It includes a
negative case for an unapproved worker mock.

The [`fixtures/slf4j-provider`](fixtures/slf4j-provider) fixture checks that
test-only SLF4J providers cannot pass runtime validation and that a packaged
runtime provider initializes the expected logging factory.
The [`domain-license-dependency`](fixtures/domain-license-dependency) fixture
checks that a compatible active library under an `org.camunda.bpm` group
survives migration. Its tests cover both synthetic license types and the
downstream membership update. Its blocked-case report shows the blocked finding
and manual follow-up required when the project owner has not approved a
replacement.

## License

[Camunda License 1.0](../CAMUNDA-LICENSE-1.0.txt)

---

## Install commands for other agents

Use `--scope user` to install globally instead of project-scoped.

```bash
# Amp (Sourcegraph)
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent amp

# Augment Code
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent augment

# Cline (VS Code)
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent cline

# Continue.dev
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent continue

# Cursor
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent cursor

# Devin
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent devin

# Gemini CLI
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent gemini-cli

# Goose (Block)
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent goose

# Grok
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent grok

# Junie (JetBrains)
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent junie

# Kilo Code
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent kilo

# Kimi Code CLI
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent kimi-cli

# Kiro CLI (AWS)
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent kiro-cli

# OpenAI Codex CLI
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent codex

# OpenCode
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent opencode

# OpenHands
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent openhands

# Qwen Code
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent qwen-code

# Replit
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent replit

# Roo Code
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent roo

# Trae
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent trae

# Warp
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent warp

# Zencoder
gh skill install camunda/camunda-7-to-8-migration-tooling migrate-c7-to-c8-code --agent zencoder
```
