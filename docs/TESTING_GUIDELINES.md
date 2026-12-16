# Testing Guidelines

This document provides comprehensive guidance for writing tests in the Camunda 7 to 8 Data Migrator project.

## Table of Contents

1. [Philosophy: Black-Box Testing](#philosophy-black-box-testing)
2. [Testing Rules (Enforced by Architecture Tests)](#testing-rules-enforced-by-architecture-tests)
   - [TR-1: Black-Box Testing - No Access to Migrator Implementation](#tr-1-black-box-testing---no-access-to-migrator-implementation)
   - [TR-2: No Direct Access to Camunda BPM Engine Implementation](#tr-2-no-direct-access-to-camunda-bpm-engine-implementation)
   - [TR-3: Test Method Naming Convention](#tr-3-test-method-naming-convention)
   - [TR-4: Tests Must Extend Appropriate Abstract Test Class](#tr-4-tests-must-extend-appropriate-abstract-test-class)
   - [TR-5: Test Classes Must End with "Test" Suffix](#tr-5-test-classes-must-end-with-test-suffix)
3. [DO: Use Observable Outputs](#-do-use-observable-outputs)
4. [DON'T: Use Internal Implementation Details](#-dont-use-internal-implementation-details)
5. [Test Structure](#test-structure)
6. [Examples by Test Type](#examples-by-test-type)
7. [White-Box Testing Exception](#white-box-testing-exception)
8. [Helper Methods](#helper-methods)
9. [Common Pitfalls](#common-pitfalls)
10. [CI Matrix and Pull Request Labels](#ci-matrix-and-pull-request-labels)
11. [Architecture Test Enforcement](#architecture-test-enforcement)
12. [Nightly CI Failures](#nightly-ci-failures)
13. [Migration Guide](#migration-guide)
14. [CI Merge Gates](#ci-merge-gates)
15. [Summary of Testing Rules](#summary-of-testing-rules)
16. [Summary Checklist](#summary-checklist)

---

## Philosophy: Black-Box Testing

All tests in the `qa` module should follow a **black-box testing approach**. This means tests verify behavior through **observable outputs** rather than internal implementation details.

### Why Black-Box Testing?

1. **Reduced coupling** - Tests don't break when internal implementation changes
2. **Better design** - Forces thinking about observable behavior
3. **Realistic scenarios** - Tests use real-world conditions
4. **Maintainability** - Tests are easier to understand and maintain
5. **Encapsulation** - Internal implementation details remain protected

---

## Testing Rules (Enforced by Architecture Tests)

### TR-1: Black-Box Testing - No Access to Migrator Implementation

**Rule:** Test classes in the `..qa..` package must not access classes in the `io.camunda.migration.data.impl` package.

**Rationale:** Tests should verify behavior through observable outputs (logs, API responses) rather than internal implementation details. This ensures tests remain stable when refactoring internal implementations.

**Exceptions:**
1. **Constants Access:** Tests may access `public static final` fields and enums from impl classes (e.g., `TYPE.HISTORY_PROCESS_INSTANCE`, logging constants)
2. **Enum Methods:** Method calls on enum types are allowed (e.g., `enum.getDisplayName()`)
3. **Test Setup/Cleanup:** Methods annotated with `@BeforeEach` or `@AfterEach` may access impl classes for test infrastructure setup
4. **White-Box Tests:** Classes or methods annotated with `@WhiteBox` are exempt (for persistence/infrastructure testing)

**Enforcement:** `ArchitectureTest.shouldNotAccessImplClasses()`

**Examples:**
```java
// ❌ BAD - Accessing internal implementation
List<IdKeyDbModel> skipped = dbClient.findSkippedProcessInstances();

// ❌ BAD - Log message hardcoded instead of using log constant
logs.assertContains("Migration of historic user task with C7 ID [" + taskId + "] skipped");

// ✅ GOOD - Log message using constant
logs.assertContains(formatMessage(SKIPPING_INSTANCE_MISSING_DEFINITION, "process", processInstance.getId(), "process"));

// ✅ GOOD - Using constants
historyMigrator.setRequestedEntityTypes(List.of(TYPE.HISTORY_PROCESS_INSTANCE));

// ✅ GOOD - White-box test for infrastructure
@WhiteBox
@Test
void shouldSaveSkipReasonToDatabase() {
    // Can access IdKeyMapper for testing persistence layer
}
```

---

### TR-2: No Direct Access to Camunda BPM Engine Implementation

**Rule:** Test classes must not access `org.camunda.bpm.engine.impl` package classes, except
`ClockUtil`, scenario-specific `ProcessEngineConfigurationImpl` access, and `@WhiteBox` tests.

**Rationale:** Using internal Camunda BPM engine classes couples tests to implementation details.
The limited exceptions support time manipulation, explicit engine-configuration scenarios, and
tests that intentionally declare white-box access.

**Exceptions:**
- `org.camunda.bpm.engine.impl.util.ClockUtil` - allowed for time manipulation
- `org.camunda.bpm.engine.impl.cfg.ProcessEngineConfigurationImpl` - allowed from test lifecycle
  and test methods when engine configuration is part of the scenario
- Classes or methods annotated with `@WhiteBox` are exempt

**Enforcement:** `ArchitectureTest.shouldNotAccessCamundaBpmEngineImplClasses()`

**Examples:**
```java
// ✅ GOOD - Using ClockUtil for time manipulation
ClockUtil.setCurrentTime(new Date());

// ❌ BAD - Using other impl classes
EnsureUtil.ensureTrue("message", condition);
```

---

### TR-3: Test Method Naming Convention

**Rule:** Test methods annotated with `@Test` or `@ParameterizedTest` must start with "should" prefix.

**Rationale:** The "should" prefix creates behavior-driven test names that clearly express expected behavior and improve test readability.

**Enforcement:** `ArchitectureTest.shouldFollowNamingConventionForTestMethods()`

**Examples:**
```java
// ✅ GOOD
@Test
void shouldSkipProcessInstanceWhenDefinitionMissing() { ... }

@Test
void shouldMigrateUserTaskWithVariables() { ... }

// ❌ BAD
@Test
void testProcessInstance() { ... }

@Test
void migrateUserTask() { ... }
```

---

### TR-4: Tests Must Extend Appropriate Abstract Test Class

**Rule:** Concrete migration behavior test classes in the `..qa..` package must extend an
appropriate abstract test class. Architecture, persistence, distribution, and utility tests are
exempt because they provide their own infrastructure or exercise isolated helpers.

**Rationale:** Extending abstract test classes ensures proper test setup, dependency injection, and access to required services.

**Allowed Base Classes:**
- `io.camunda.migration.data.qa.AbstractMigratorTest`
- `io.camunda.migration.data.qa.history.HistoryMigrationAbstractTest`
- `io.camunda.migration.data.qa.runtime.RuntimeMigrationAbstractTest`
- Any class ending with `AbstractTest`

**Enforcement:** `ArchitectureTest.shouldExtendAppropriateAbstractTestClass()`

---

### TR-5: Test Classes Must End with "Test" Suffix

**Rule:** Concrete classes in the `..qa..` package that contain methods annotated with `@Test`
or `@ParameterizedTest` must have a simple name ending with "Test". Abstract test bases are exempt.

**Rationale:** Following the standard JUnit naming convention ensures test classes are recognized by test runners and build tools.

**Enforcement:** `ArchitectureTest.shouldHaveTestSuffixForTestClasses()`

---

## ✅ DO: Use Observable Outputs

### 1. Log Assertions

Use `LogCapturer` to verify that the correct behavior occurred:

```java
@RegisterExtension
protected LogCapturer logs = LogCapturer.create()
    .captureForType(RuntimeMigrator.class);

@Test
void shouldSkipProcessInstanceWhenDefinitionMissing() {
    // given
    deployer.deployCamunda7Process("process.bpmn");
    var instance = runtimeService.startProcessInstanceByKey("processId");
    
    // when
    runtimeMigrator.start();
    
    // then: verify via logs
    logs.assertContains(formatMessage(
        SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR,
        instance.getId(),
        "No C8 deployment found"));
    assertThatProcessInstanceCountIsEqualTo(0);
}
```

**Best Practices:**
- Always use log constants from `*Logs` classes (never string literals)
- Use the `formatMessage()` helper to substitute placeholders
- Verify both that the skip occurred AND that no instance was migrated

### 2. C8 API Queries

Verify migration results by querying the C8 API:

```java
@Test
void shouldMigrateProcessInstanceSuccessfully() {
    // given
    deployer.deployProcessInC7AndC8("process.bpmn");
    var c7Instance = runtimeService.startProcessInstanceByKey("processId");
    
    // when
    runtimeMigrator.start();
    
    // then: verify via C8 API
    List<ProcessInstance> instances = camundaClient
        .newProcessInstanceSearchRequest()
        .execute()
        .items();
    assertThat(instances).hasSize(1);
    assertThat(instances.get(0).getProcessDefinitionId()).isEqualTo("processId");
}
```

**Available Query Methods:**
- `camundaClient.new*earchRequest()`
- `rdbmsService.get*Reader().search(...)`
- Helper methods in abstract test classes (e.g., `searchHistoricProcessInstances()`)

### 3. Real-World Skip Scenarios

Create realistic scenarios where migration skips:

```java
@Test
void shouldSkipUserTaskWhenProcessInstanceNotMigrated() {
    // given: user task without its parent process instance
    deployer.deployCamunda7Process("userTaskProcess.bpmn");
    var c7Instance = runtimeService.startProcessInstanceByKey("userTaskProcessId");
    var task = taskService.createTaskQuery().singleResult();
    
    // when: migrate user tasks WITHOUT migrating process instances first
    historyMigrator.migrateByType(HISTORY_PROCESS_DEFINITION);
    historyMigrator.migrateByType(HISTORY_USER_TASK); // Real-World skip - no parent
    
    // then: verify skip via logs
    logs.assertContains(formatMessage(
        SKIPPING_USER_TASK_MISSING_PROCESS,
        task.getId()));
}
```

**Common Real-World Skip Scenarios:**
- Missing parent entities (migrate children without parents)
- Missing C8 deployment (C7 process without C8 equivalent)
- Missing BPMN elements (C7 element not in C8 model)
- Validation errors (multi-instance, unsupported features)

---

## ❌ DON'T: Use Internal Implementation Details

### Don't Access DbClient

```java
// ❌ BAD - White-box testing
List<IdKeyDbModel> skipped = dbClient.findSkippedProcessInstances();
assertThat(skipped).hasSize(1);
assertThat(skipped.get(0).getC7Id()).isEqualTo(instanceId);
```

**Why this is bad:**
- Couples tests to database schema
- Tests internal state instead of observable behavior
- Makes refactoring of implementation difficult
- Doesn't reflect how users interact with the system

### Don't Query IdKeyMapper Directly

```java
// ❌ BAD - Accessing internal mapping
Long c8Key = idKeyMapper.findC8KeyByC7IdAndType(c7Id, TYPE.RUNTIME_PROCESS_INSTANCE);
assertThat(c8Key).isNotNull();
```

**Better approach:** Query C8 API to verify the instance exists in C8.

### Don't Manipulate Internal State

```java
// ❌ BAD - Artificially creating skip state
dbClient.insert(instanceId, null, TYPE.RUNTIME_PROCESS_INSTANCE);
```

**Better approach:** Create real-world skip scenarios by setting up realistic conditions.

### Don't Use String Literals in Log Assertions

```java
// ❌ BAD - String literal
logs.assertContains("Migration of historic process instance with C7 ID [" + id + "] skipped");

// ✅ GOOD - Using constant
logs.assertContains(formatMessage(SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR, id, reason));
```

**Why:** Using constants ensures consistency and makes refactoring safer.

---

## Test Structure

### Given-When-Then Pattern

All tests should follow the Given-When-Then structure:

```java
@Test
void shouldMigrateProcessWithUserTask() {
    // given: describe the initial state
    deployer.deployProcessInC7AndC8("userTaskProcess.bpmn");
    var c7Instance = runtimeService.startProcessInstanceByKey("processId");
    var task = taskService.createTaskQuery().singleResult();
    
    // when: perform the action being tested
    runtimeMigrator.start();
    
    // then: verify the expected outcome
    var c8Instances = searchProcessInstances();
    assertThat(c8Instances).hasSize(1);
    logs.assertContains(formatMessage(MIGRATED_PROCESS_INSTANCE, c7Instance.getId()));
}
```

### Test Naming

Test methods must start with "should" followed by the expected behavior:

```java
// ✅ GOOD
void shouldSkipProcessInstanceWhenDefinitionMissing()
void shouldMigrateUserTaskWithVariables()
void shouldRetryFailedProcessInstanceMigration()

// ❌ BAD
void testProcessInstance()
void migrateUserTask()
void processInstanceMigration()
```

---

## Examples by Test Type

### Runtime Migration Tests

**Base class:** `RuntimeMigrationAbstractTest`

**Focus:** Migrating active process instances with their execution state

```java
public class ProcessInstanceMigrationTest extends RuntimeMigrationAbstractTest {
    
    @RegisterExtension
    protected LogCapturer logs = LogCapturer.create()
        .captureForType(RuntimeMigrator.class);
    
    @Test
    void shouldMigrateActiveProcessInstance() {
        // given
        deployer.deployProcessInC7AndC8("simpleProcess.bpmn");
        var c7Instance = runtimeService.startProcessInstanceByKey("simpleProcess");
        
        // when
        runtimeMigrator.start();
        
        // then: verify via C8 API
        assertThatProcessInstanceCountIsEqualTo(1);
        var c8Instances = searchProcessInstances();
        assertThat(c8Instances.get(0).getProcessDefinitionId()).isEqualTo("simpleProcess");
        
        // and: verify via logs
        logs.assertContains(formatMessage(MIGRATED_PROCESS_INSTANCE, c7Instance.getId()));
    }
}
```

### History Migration Tests

**Base class:** `HistoryMigrationAbstractTest`

**Focus:** Migrating completed process instances and their history

```java
public class HistoryProcessInstanceTest extends HistoryMigrationAbstractTest {
    
    @RegisterExtension
    protected LogCapturer logs = LogCapturer.create()
        .captureForType(HistoryMigrator.class);
    
    @Test
    void shouldMigrateCompletedProcessInstance() {
        // given
        deployer.deployProcessInC7AndC8("process.bpmn");
        var c7Instance = runtimeService.startProcessInstanceByKey("processId");
        completeProcessInstance(c7Instance.getId());
        
        // when
        historyMigrator.migrate();
        
        // then
        var c8History = searchHistoricProcessInstances();
        assertThat(c8History).hasSize(1);
        assertThat(c8History.get(0).getProcessDefinitionId()).isEqualTo("processId");
    }
}
```

### Distribution Smoke Tests

Run smoke tests against the assembled ZIP, not a loose classpath:

```bash
mvn -B -ntp -pl data-migrator/assembly,data-migrator/qa -am install -DskipTests
mvn -B -ntp -Pintegration -pl data-migrator/qa/integration-tests test -Dtest=DistributionSmokeTest
```

File-logging scenarios must not depend on an unavailable Camunda 8 endpoint or
incidental startup warnings. Use deterministic local operations: list and clean
up an empty schema with INFO logging, or reject history migration without a C8
datasource at the shipped WARN level. Verify the exit code, a nonempty file at the
configured path, and the expected event in both console and file output. Cover
the default path and a custom path.

Capture subprocess output without blocking the exit deadline. Include the exit
status and captured output in assertion failures, and retain process-tree cleanup
for timeouts and failures.

### Skip/Retry Tests

**Focus:** Verifying skip behavior and retry mechanisms

```java
@Test
void shouldSkipAndThenRetryAfterFix() {
    // given: create skip scenario
    deployer.deployCamunda7Process("process.bpmn"); // No C8 deployment
    var c7Instance = runtimeService.startProcessInstanceByKey("processId");
    
    // when: first migration attempt
    runtimeMigrator.start();
    
    // then: verify skip
    logs.assertContains(formatMessage(
        SKIPPING_PROCESS_INSTANCE_VALIDATION_ERROR,
        c7Instance.getId(),
        "No C8 deployment found"));
    assertThatProcessInstanceCountIsEqualTo(0);
    
    // given: fix the issue
    deployer.deployCamunda8Process("process.bpmn");
    logs.reset();
    
    // when: retry migration
    runtimeMigrator.start();
    
    // then: verify success
    assertThatProcessInstanceCountIsEqualTo(1);
    logs.assertContains(formatMessage(MIGRATED_PROCESS_INSTANCE, c7Instance.getId()));
}
```

---

## White-Box Testing Exception

For tests that **must** access internal implementation (e.g., testing database schema, persistence layer), use the `@WhiteBox` annotation:

```java
// Class-level annotation - all methods exempt
@WhiteBox
public class SaveSkipReasonTest extends RuntimeMigrationAbstractTest {
    
    @Autowired
    protected IdKeyMapper idKeyMapper; // Allowed in @WhiteBox tests
    
    @Test
    void shouldSaveSkipReasonToDatabase() {
        // Can access internal components
        var skipped = idKeyMapper.findSkippedByType(TYPE.RUNTIME_PROCESS_INSTANCE, 0, 100);
        assertThat(skipped).hasSize(1);
    }
}

// Method-level annotation - only specific method exempt
public class MigrationTest extends RuntimeMigrationAbstractTest {
    
    @Test
    void shouldFollowBlackBoxRules() {
        // Must use logs and C8 API
    }
    
    @Test
    @WhiteBox
    void shouldTestInternalMapping() {
        // This specific test can access impl classes
    }
}
```

**When to use `@WhiteBox`:**
- Testing database schema operations
- Testing persistence layer behavior
- Testing internal component integration

**Important:** Use sparingly. Most tests should follow black-box principles.

---

## Helper Methods

### AbstractMigratorTest

Base class for all migrator tests, provides:

- `deployer` - Deploy BPMN processes to C7 and/or C8
- `runtimeService`, `historyService`, `taskService` - C7 engine services
- `camundaClient` - C8 API client
- `formatMessage(template, args...)` - Format log messages with placeholders

### RuntimeMigrationAbstractTest

Extends `AbstractMigratorTest`, adds:

- `runtimeMigrator` - Runtime migration component
- `assertThatProcessInstanceCountIsEqualTo(count)` - Verify C8 instance count
- `searchProcessInstances()` - Query C8 process instances
- Automatic cleanup after each test

### HistoryMigrationAbstractTest

Extends `AbstractMigratorTest`, adds:

- `historyMigrator` - History migration component
- `searchHistoricProcessInstances()` - Query C8 history
- `completeProcessInstance(id)` - Complete a C7 process instance
- Various entity-specific search methods

---

## Common Pitfalls

### ❌ Counting Skips via Database
```java
// BAD
long skipCount = dbClient.countSkippedByType(TYPE.RUNTIME_PROCESS_INSTANCE);
```

**Fix:** Count log events instead:
```java
// GOOD
long skipCount = logs.getEvents().stream()
    .filter(event -> event.getMessage().contains("skipped"))
    .count();
```

### ❌ Verifying Mapping via Database
```java
// BAD
boolean hasMapp ing = dbClient.checkHasC8KeyByC7IdAndType(c7Id, type);
```

**Fix:** Query C8 API to verify entity exists:
```java
// GOOD
var c8Instances = searchProcessInstances();
assertThat(c8Instances).hasSize(1);
```

### ❌ Artificial Skip Scenarios
```java
// BAD - manually inserting skip record
dbClient.insert(c7Id, null, TYPE.RUNTIME_PROCESS_INSTANCE);
```

**Fix:** Create real-world skip conditions:
```java
// GOOD - real-world skip from missing deployment
deployer.deployCamunda7Process("process.bpmn"); // No C8 deployment
runtimeService.startProcessInstanceByKey("processId");
runtimeMigrator.start(); // Will skip
```

---

## CI Matrix and Pull Request Labels

A pull request runs the Linux jobs against the current Camunda 8 version by default. The previous-version compatibility test jobs are label-gated (`ci:previous-c8-version`), but `compile-previous-version` is not: it runs automatically when the pull request touches `data-migrator/`, `code-conversion/`, `diagram-converter/`, `.github/`, `.mvn/`, the Maven wrapper or the root `pom.xml`, and `ci-summary` requires it whenever it runs. The nightly `CI` run (`schedule`, 05:00 UTC) and manual `workflow_dispatch` runs execute the full matrix. The `CI Summary Gate` (`ci-summary`) is the merge-blocking aggregate: it fails when a job it expects to run is skipped or does not succeed, and it ignores jobs that are skipped by design.

`npm-audit` audits the four frontend and e2e npm projects. It gates a pull request only when the pull request changes a `package.json` or `package-lock.json` of one of them; otherwise it is skipped and `ci-summary` does not expect it, because a new advisory says nothing about the pull request's change. It always runs, and is required, on the nightly and manual runs, so a new advisory against existing dependencies shows up in the `nightly-red` issue (see [Nightly CI Failures](#nightly-ci-failures)) instead of blocking unrelated pull requests. A pull request that changes only the npm manifests under `data-migrator/plugins/cockpit/frontend/` or `data-migrator/qa/e2e-tests/` also skips the H2 jobs `it-runtime-h2` and `it-identity-h2`, which do not use those packages, unless the `ci:runtime` or `ci:identity` label selects them. The other database-scope jobs stay enabled: `it-history-h2`, `e2e`, and the default PostgreSQL `it-runtime-db`, `it-identity-db` and `it-history-db`. `distro` still builds the cockpit frontend and `e2e` still uses the e2e-tests dependencies.

A new push to a pull request cancels the `CI` run still in progress for the previous commit, so only the newest commit holds a `CI Summary Gate` result. The cancelled run belongs to the old head and does not appear on the new one. Runs started by `schedule`, `workflow_dispatch` and `ci-label.yml` are never cancelled and never cancel another run. Cancelling a run by hand, including a `workflow_dispatch` run on the pull request branch, leaves a failed `CI Summary Gate` on that commit; push a new commit to get a clean one. Re-running an old `CI` run from the Actions tab while a newer push is in progress can cancel the newer run, so re-run only the latest run.

Add a label to a pull request to opt in to more of the matrix. Adding or removing a `ci:` label re-runs CI through `ci-label.yml`. A label must exist in the repository before you can apply it; create it with the same colour as the other `ci:` labels if it is missing.

| Label | Effect on the pull request |
| --- | --- |
| `ci:windows` | Also runs the Windows jobs `code-conversion-windows`, `diagram-converter-windows` and `it-history-h2-windows`. Each still honors its path filter (and `it-history-h2-windows` its history scope), so the label only runs the Windows job for a module the pull request touches. On a run triggered by a push, the label makes `ci-summary` require them. When the label is added after a run, `ci-label.yml` starts a separate run whose summary check is named `CI label escalation / CI Summary Gate`; whether its failures block the merge depends on branch protection (the repository ruleset currently requires only `CI Summary Gate`), so check the Windows results before merging. |
| `ci:runtime`, `ci:history`, `ci:identity` | Select the H2 integration test scope. |
| `ci:e2e` | Run the end-to-end tests. |
| `ci:db:postgresql`, `ci:db:oracle`, `ci:db:mysql`, `ci:db:mariadb`, `ci:db:sqlserver`, `ci:db:all` | Run the integration tests on the labelled database(s). |
| `ci:db:cross-vendor` | Run the cross-vendor history test (Camunda 7 on SQL Server, Camunda 8 on PostgreSQL). |
| `ci:previous-c8-version` | Run the compatibility jobs against the previous Camunda 8 version. |

Windows-only regressions are not caught on a pull request unless it carries `ci:windows`; the nightly run reports them, up to about a day later. Add `ci:windows` when a change touches file paths, line endings, encodings, process launching or other platform-specific behavior.

---

## Architecture Test Enforcement

The `ArchitectureTest` class automatically enforces these guidelines:

- **Fails** if tests access `DbClient` (compilation error - it's package-private)
- **Fails** if tests access `IdKeyMapper` (except in abstract classes or `@WhiteBox` tests)
- **Fails** if tests access `..impl..` package classes (except logging constants, or `@WhiteBox` tests)
- **Fails** if tests don't follow naming conventions
- **Fails** if tests don't extend proper base class

Run architecture tests:
```bash
mvn install -DskipTests -pl data-migrator/distro -am && \
  mvn test -Pintegration -pl data-migrator/qa/integration-tests -Dtest=ArchitectureTest
```

---

## Nightly CI Failures

The `CI` workflow also runs every night on `main`. When that scheduled run is red (`failure`, `timed_out` or `cancelled`), the `Nightly report` workflow (`.github/workflows/nightly-report.yml`) opens an issue titled `Nightly CI red: <date>` with the label `nightly-red`. The issue lists the failed jobs grouped by job family, each with a link and the failed step.

- While the issue is open, every further red night adds a comment with the failed jobs and what is new, still failing, or no longer failing since the previous report.
- The first green night adds a comment and closes the issue.
- Investigate a failure and fix its cause; do not close the issue by hand, and do not dismiss a failure without confirming the cause.
- To preview the report for an existing nightly run without writing anything, run the `Nightly report` workflow manually from `main` with the run id and `dry_run` left on; the rendered report appears in the job summary.

---

## Migration Guide

If you find existing white-box tests that need refactoring:

### Step 1: Identify the Behavior
What is this test actually verifying? Focus on the observable outcome, not the internal state.

### Step 2: Find Observable Outputs
- What logs does the migrator produce?
- What changes in C8 can be queried?
- What user-visible behavior occurs?

### Step 3: Create Real-World Scenarios
Instead of manipulating internal state, set up realistic conditions that produce the behavior.

### Step 4: Rewrite Assertions
Replace database queries with log assertions and C8 API queries.

### Step 5: Remove Internal Dependencies
Remove imports of `DbClient`, `IdKeyMapper`, and other `..impl..` classes.

---

## Getting Help

- **Architecture Rules:** See [ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md) for enforced constraints
- **Code Review:** See [CODE_REVIEW_CHECKLIST.md](CODE_REVIEW_CHECKLIST.md) for review guidelines
- **Questions:** Ask in team channels or create a discussion issue

---

## CI Merge Gates

`CI Summary Gate` (`ci-summary`) is the merge-blocking aggregate for pull requests. It requires the main build/test jobs, including the H2 integration jobs, and all applicable single-vendor database matrix jobs (`it-runtime-db`, `it-history-db`, and `it-identity-db`). Data-migrator or shared/build changes run the PostgreSQL matrix by default; `ci:db:postgresql`, `ci:db:oracle`, `ci:db:mysql`, `ci:db:mariadb`, `ci:db:sqlserver`, and `ci:db:all` select database runs. If a matrix is selected, all of its applicable results must pass. Path-filtered skips are expected only when the corresponding tests are not selected.

The cross-vendor history job (`ci:db:cross-vendor`), database/Camunda-version compatibility matrix, and previous-Camunda-version jobs (`ci:previous-c8-version`) are opt-in, scheduled, or manually dispatched and remain asynchronous; they do not gate pull-request merges. The default database selection runs alongside the other tests rather than serially. Individual database jobs retain their existing 70-minute timeout; broad multi-database selections can add substantial PR feedback time, so they remain opt-in.

---

## Summary of Testing Rules

| Rule ID | Description | Enforcement Method |
|---------|-------------|-------------------|
| TR-1 | No access to impl package | `shouldNotAccessImplClasses()` |
| TR-2 | No Camunda BPM impl access (except ClockUtil) | `shouldNotAccessCamundaBpmEngineImplClasses()` |
| TR-3 | Test methods start with "should" | `shouldFollowNamingConventionForTestMethods()` |
| TR-4 | Tests extend abstract test class | `shouldExtendAppropriateAbstractTestClass()` |
| TR-5 | Test classes end with "Test" suffix | `shouldHaveTestSuffixForTestClasses()` |

For non-testing architecture rules (visibility, package organization, logging), see [ARCHITECTURE_RULES.md](ARCHITECTURE_RULES.md).

---

## Summary Checklist

Before submitting a test PR, verify:

- [ ] Tests use `LogCapturer` for behavioral verification
- [ ] Tests query C8 API to verify migration results
- [ ] Tests create real-world skip scenarios
- [ ] Tests use log constants (no string literals)
- [ ] Tests follow Given-When-Then structure
- [ ] Test methods start with "should"
- [ ] Tests extend appropriate abstract base class
- [ ] No imports of `DbClient`, `IdKeyMapper`, or other `..impl..` classes (unless `@WhiteBox`)
- [ ] `ArchitectureTest` passes locally
