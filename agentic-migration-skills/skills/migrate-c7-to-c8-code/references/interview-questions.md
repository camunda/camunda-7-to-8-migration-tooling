# Interview Questions Reference

Every instruction in this reference is mandatory. "Never" means MUST NOT. A preference is marked (SHOULD) and an option is marked (MAY).

## Pre-Interview Detection

Pick a candidate project root from the provided argument or the current working directory. Then run
the Step 1 detection in `SKILL.md`. The detection shapes the scope question. The confirmed scan after
Q1 gates whether to offer C7 engine options.
For an unattended run, check configured test source sets for candidate files before the early
test choice. Step 2 still classifies every test method.

## Question Batching Rules

- At most 4 questions per prompt
- Every question with `options` must have at least 2 options
- Follow the prompt order in `SKILL.md` Step 1

Ask Question 7 in a separate prompt after Step 2 identifies an HTTP topology. Do not add it to
Prompt 3 because that prompt can already contain four questions.

Ask Question 8 in a separate prompt after the Step 2 Test Inventory when no applicable early
test choice exists. Do not ask Question 8 in an earlier prompt.

---

## Question 1 - Project Location

Confirm the detected project root. Provide two options:
- Use `<detected path>` (recommended)
- Enter a different path

---

## Question 2 - Target Camunda 8 Version

Options (user cannot select anything else):
- 8.10 (latest stable, default) - includes all features from 8.8 and 8.9
- 8.9 (earlier stable) - adds Business ID (business key successor), BPMN conditional events, global
  user task listeners, batch delete, and History/Identity Data Migrator
- 8.8 - first version with unified Orchestration Cluster API, CamundaClient, and Camunda Process
  Test. Runtime Data Migrator is available; history is experimental and identity is unavailable. No
  Business ID (use tags), no conditional events.

Record the concrete major.minor and use it throughout. Also pass to Diagram Converter as `--platform-version`.

---

## Question 3 - Migration Scope

Tailor wording to the detection. Options:
The user can select any combination of Code, Models, and Data. Assessment only is exclusive.

| Scope | Work |
|---|---|
| Code | Java/Spring code and tests. Run Part A. |
| Models | BPMN/DMN diagrams. Run Part B. |
| Data | Runtime, history, and identity data. Ask for the modes and run Part D. |
| Assessment only | Scan and report. Do not migrate Code, Models, or Data. |

Recommend Code + Models when both are present. Recommend Data only when the user requests it.
When Data is selected, ask which modes the user wants: runtime, history, and/or identity.
Do not infer modes from a general request to migrate data.

When no local model files are found, recommend Code only when Code files exist and the user has
not selected Data. Preserve every explicit Data selection.
Offer the C7 engine source only when the user selects Models, with or without Code or Data.

---

## Question 4 - Code Migration Approach

Include only if code files present and user selected code migration. Options:
- A. OpenRewrite (recipe-assisted) + AI - use for repeated, supported, syntactic transformations or a
  deterministic first diff. Recipes require Java 21-25. Expect scaffolding, TODOs, and cleanup.
- B. AI only (AI-first, recommended with a capable coding model) - use for semantic, mixed, or
  complex code. Use it when OpenRewrite cannot run. This path has no skill-level Java requirement.
  Model quality affects the result.
- C. Assessment only - scan codebase and produce report, no code changes

---

## Question 5 - Model Source and Migration Approach

Include only if user selected model migration.

### If local model files found (show M1-M3):
- M1. Diagram Converter CLI (deterministic) + AI (recommended) - requires Java 21 or later with no
  upper bound. Produces converted files and analysis reports.
- M2. Agentic AI - rewrites BPMN/DMN XML directly. No local Java is required.
- M3. Online Diagram Converter (hosted) - use https://diagram-converter.camunda.io/. No local Java is required.

### If no local model files found (show E1-E2):
- E1. Camunda 7 engine (recommended) - fetch definitions from C7 REST API, then use M1's Java
  requirement for the local CLI.
- E2. Provide a model path - wait for user to provide another file/directory

For Code + models, preflight Java separately for each selected phase with the Java runtime table in
`SKILL.md`.

## Question 5a - Model Execution Mode

Include only when the user selected **Models only** and M1 or M2.

Options:
- **Analyze-only** - Run the M1 `--check` or M2 read-only pass. Report findings. Do not create
  converted copies, forms, or fixes.
- **Convert models** - Run the selected model approach. Continue with form and finding follow-up.

---

## Question 6 - Build Tool

Include only if scope includes code, approach is A, and detection was ambiguous (both Maven and Gradle found, or neither). If exactly one detected, state it rather than asking.

## Early Test Choice - Unattended Runs

The user can explicitly select **Run tests** or **Migrate tests only** in the initial request or
execution configuration. Record whether the choice came from either source.

When the user requests an unattended run or a limited question window, offer an early test choice
in a separate prompt after Questions 4 to 6. Offer it only when all these conditions hold:

- The target is Camunda 8.9 or later.
- The scope includes code, and the code approach is A or B.
- The detected project contains a candidate C7 test source.

Explain that Step 2 has not classified the tests yet. Explain the C7 baseline and CPT runtime
requirements from Question 8. Offer these options:

- **Run tests** — run the C7 baseline before migration, then run the migrated CPT suites.
- **Migrate tests only** — compile migrated tests without running either test suite.
- **Decide after assessment** — ask Question 8 if Step 2 finds a migratable test.

Do not select an option for the user. A form default or a request to run autonomously does not
authorize either test mode. Record an explicit early answer as `early prompt` in the
`MIGRATION_REPORT.md` decision log after Step 2.

Keep an explicit initial-request or execution-configuration answer without an early prompt.
Never treat silence, a tool-trust setting, or **Decide after assessment** as a test mode.

## Question 7 - Application and Engine HTTP Topology

Ask after the Step 2 code inventory only when the production-source inventory identifies a Spring
web server, an application HTTP endpoint, a health check, or a Camunda 7 Engine REST call.

Show production application and management bind addresses and ports from the inventory.
Show production application-owned routes, Engine REST routes, outbound Engine REST call sites, health
dependencies, and known consumers from the inventory.
Ask the user to confirm the target application bind address and port.
Ask the user to confirm the Camunda REST base address and the authentication mode.
Where the management server uses a separate bind address or port, ask the user to confirm its bind
address and port.

Do not ask for decisions about test-only Engine REST calls.

For every production application endpoint or production Engine REST call, ask the user to select a
target:

| Target | Use when |
|---|---|
| Camunda 8 Orchestration Cluster API | A documented C8 operation replaces the C7 Engine REST call. |
| Deliberate application API | The route is part of the application's own contract. |
| Manual migration follow-up | The replacement or endpoint-removal plan needs a decision. |

Do not offer a proxy or recreation of the C7 `/engine-rest` API. See
`http-topology-migration.md` for the inventory, decision record, and validation.

## Question 8 - Test Execution

Ask only when every condition in the first row below applies:

| Scope | Code approach | Target | Test Inventory | Ask Question 8 |
|---|---|---|---|---|
| Code only or Code + models | A or B | 8.9 or later | At least one test has handling **Migrate**, **Migrate to CPT**, or **Migrate (lower priority)** | Yes |
| Assessment only or Models only | Any | Any | Any | No |
| Any | C | Any | Any | No |
| Any | A or B | 8.8 | Any | No |
| Any | A or B | 8.9 or later | No test has handling **Migrate**, **Migrate to CPT**, or **Migrate (lower priority)** | No |

The **Yes** row means that the skill needs a test choice. Resolve it with this table after Step 2:

| Step 2 trigger | Earlier explicit test choice | Action |
|---|---|---|
| No | Any | Discard the early choice. Omit `test_run_mode`. |
| Yes | Run tests or Migrate tests only, with unchanged target, scope, and code approach | Present the context below. Record the choice and its origin. Do not ask again. |
| Yes | Missing, deferred, declined, or invalidated by a changed target, scope, or code approach | Present the context below. Ask Question 8 in a separate prompt. |

Show this context before the options:

- The number of tests to migrate, grouped by test kind.
- Every test with handling **Report only**, with its reason.
- The test commands found for each module in project documentation and the CI inventory.
- That CPT starts the Camunda 8 runtime in Docker through Testcontainers by default.
- Whether `docker info` succeeds and that a remote CPT runtime is an alternative.
- That the skill will test the resolved CPT runtime after migration. `docker info` alone cannot
  check the Java Docker client's compatibility.

Ask:

> How should the skill handle test execution for this migration?

Options:

- **Run tests (recommended, default)** — Run the Camunda 7 tests before Step 3 changes any file
  and record the baseline. Migrate the tests, run the CPT tests, and apply the test safeguards.
- **Migrate tests only** — Migrate the tests and compile them. Do not run any test suite.
  `MIGRATION_REPORT.md` will mark test verification as not verified and give a verification plan.

Require the user to select an option explicitly. A recommendation or preselected default is not an
answer.
An explicit earlier choice satisfies this requirement only when the table above preserves it.
Record `initial request`, `execution configuration`, `early prompt`, or `Question 8` as its origin
in `MIGRATION_REPORT.md`. Never write the full request or configuration into that decision log.

## Question 8 runtime notice for decision tests

When the skill asks Question 8 and the Test Inventory includes a standalone DMN decision test,
the skill includes this notice:

> Camunda 7 evaluated DMN with an in-process engine. The CPT test needs a Camunda 8 runtime. CPT uses Docker by default. You can configure a remote runtime instead.
