# Diagram Converter - Agent Instructions

See also the root [AGENTS.md](../AGENTS.md) for repo-wide conventions (commit messages, PR guidelines, CI, license headers, always-green policy, defect-category discipline).

## Overview

The diagram-converter analyzes and converts BPMN/DMN models from Camunda 7 to Camunda 8 format. Six submodules: `core/` (conversion engine), `cli/` (Picocli command-line tool), `webapp/` (Spring Boot REST API + React SPA), `extension-example/` (SPI reference, not released), `camunda8-oracle/` (tests against the Camunda 8 DMN engine, not released), `qa/` (Testcontainers integration tests of the packaged CLI jar, not released).

## Build Commands

```bash
# Full build (auto-formats code via Spotless)
cd diagram-converter && mvn clean install

# Build without tests
cd diagram-converter && mvn clean install -DskipTests

# Format check only (CI mode — fails on violations); keep -Pdistro, see below
mvn verify -Pdistro,checkFormat

# Full CI build (what CI runs)
mvn verify -Pdistro,checkFormat --batch-mode

# Frontend (webapp)
cd diagram-converter/webapp/src/main/javascript && npm install && npm run build
```

Key profiles: `autoFormat` (default, auto-fixes formatting), `checkFormat` (CI, fails on violations), `distro` (default, adds extension-example, camunda8-oracle and qa), `central-release` (only the published core, webapp, and cli modules, which are always built).
Activating `checkFormat` alone deactivates the default `distro` profile. The `require-module-set` enforcer rule then fails the build instead of silently skipping modules, so always pass `-Pdistro` or `-Pcentral-release` with it.

## Architecture: Two-Phase Conversion

The core uses a **visitor + conversion** pattern with strict phase separation:

**Phase 1 — Visiting (read-only):** `DiagramConverter.traverse()` walks the DOM depth-first. Registered `DomElementVisitor` implementations inspect elements and populate `Convertible` data objects with transformation metadata, record messages, and mark elements/attributes for removal. **Visitors must not modify the DOM.**

**Phase 2 — Conversion (DOM mutation):** `DiagramConverter.check()` executes removals, then invokes `Conversion` implementations against the `Convertible` objects. Conversions modify the XML (add Zeebe extension elements, transform expressions, etc.).

This separation prevents visitors from interfering with each other. All DOM mutations happen in Phase 2.

## Adding New Element/Attribute Support

When adding a new BPMN element or attribute handler:

1. Create or modify a `Visitor` in `visitor/impl/`
2. Create or reuse a `Convertible` in `convertible/`
3. Create or extend a `Conversion` in `conversion/`
4. Register new visitors/conversions in their `META-INF/services/` files
5. Add YAML test cases in `core/src/test/resources/BPMN_CONVERSION.yaml`

See `extension-example/` for a working reference showing both direct `DomElementVisitor` implementation and `AbstractSupportedAttributeVisitor` subclassing.

## Message Conventions

`MessageFactory` produces messages with severity levels (WARNING, TASK, REVIEW, INFO) from [Mustache](https://mustache.github.io/) templates in `core/src/main/resources/message-templates.properties`. When adding new messages:
- Add a template entry in `message-templates.properties` with `.message`, `.severity`, and `.link` keys
- **Always include a `.link` field** pointing to the relevant Camunda docs page
- Add a static factory method in `MessageFactory`

## Version Gating

`SemanticVersion` enum controls feature availability per target Camunda 8 version. When a feature is only available from a specific version, check `version.ordinal() >= SemanticVersion._8_X.ordinal()` in the visitor before emitting messages or scheduling conversions.

## Testing

YAML-driven conversion tests in `BpmnConversionTest` are the primary test mechanism. Each case defines `givenBpmn`, `expectedBpmn`, `expectedMessages`, and optional `properties` (e.g., `platformVersion`). New BPMN element support must include test cases here.

`CoverageTest` validates all BPMN element types have corresponding visitors — fails if a new element type is added upstream without a visitor.

When a check claims how Camunda 7 or Camunda 8 behaves, test the claim against the engine, not only against reasoning about the code:

- `core` uses the Camunda 7 DMN engine (`camunda-engine-dmn`, test scope) as an oracle, e.g. `RequiredDecisionOutputReferenceCamunda7Test`. Fixtures in `core/src/test/resources/required-decision-outputs/` pin their Camunda 7 results in `camunda7-results.txt`.
- `camunda8-oracle` converts those fixtures and checks that the Camunda 8 DMN engine (dmn-scala) returns the pinned Camunda 7 results, with the references the converter rewrote itself; findings it can't rewrite must stay tasks. To cover a new shape, add a fixture decision and a results line. The two engines ship incompatible FEEL engines, so they can't share a test classpath: keep dmn-scala out of `core`.

`qa` holds black-box integration tests (`*IT`, run by failsafe in `mvn verify`) that drive the packaged CLI fat jar with `java -jar`. They need Docker and are skipped without it:

- `CliJarSmokeIT` checks the jar manifest and argument passing (`--version`, `--platform-version`, option errors and exit codes).
- `ConvertEngineCommandCamunda7IT` runs the `engine` command against a Camunda 7 engine started in a container. There are no public Camunda 7 images, so `qa` packages its own minimal Spring Boot engine app (`src/main`, classifier `camunda7-engine`) and runs it in an `eclipse-temurin:21-jre-alpine` container.
- `ConvertedBpmnZeebeDeploymentIT` deploys a converted BPMN to `camunda/camunda` (H2 secondary storage). The image defaults to `${version.camunda-8.previous}` and the test fails if its minor version differs from the converter's default target; keep both aligned. Override with `-Dcamunda8.docker.image=...`.

## Deployment

The webapp runs at https://diagram-converter.camunda.io (Docker on AWS ECS, `eclipse-temurin:21-jre-alpine`, health check at `/actuator/health`). Deployment via `.github/workflows/deploy-diagram-converter.yml`.
