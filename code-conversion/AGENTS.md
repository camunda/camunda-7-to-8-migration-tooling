# Code Conversion - Agent Instructions

See also the root [AGENTS.md](../AGENTS.md) for repo-wide conventions (commit messages, PR guidelines, CI, license headers, always-green policy, defect-category discipline).

## Overview

The code-conversion module helps migrate Camunda 7 Java code to Camunda 8. Three submodules: `recipes/` (OpenRewrite automated refactoring), `patterns/` (markdown migration pattern catalog), `api-mapping/` (React webapp mapping C7→C8 API endpoints).

## Build Commands

```bash
# All code-conversion modules: build + test (from the repository root)
mvn -f code-conversion/pom.xml clean install

# Recipes only: verification (from the repository root)
mvn verify -pl code-conversion/recipes -am

# Patterns: regenerate catalog (must be in sync or CI fails)
cd code-conversion/patterns && node generate-catalog.js && node generate-all-in-one.js

# API-mapping: build frontend (includes smoke tests)
cd code-conversion/api-mapping && npm ci && npm run build

# API-mapping: smoke tests only (build + serve + headless Chrome render)
cd code-conversion/api-mapping && npm test
```

The recipes module is always built. The default `distro` profile adds the
pattern code examples and the example process solution. The `central-release`
profile builds only recipes for Maven Central.
This module does not define `checkFormat` or configure Spotless. Do not use
`-PcheckFormat` as evidence that code-conversion formatting was checked.

## Recipes Module

OpenRewrite recipes for automated Java code refactoring. Organized by code type and migration phase:

- **Code types:** client (ProcessEngine), delegate (JavaDelegate), external (ExternalTaskHandler)
- **Phases:** prepare (add C8 deps, inject stubs) → migrate (refactor code) → cleanup (remove C7 code/imports)

Phase ordering matters — composite recipes enforce this sequence.

Recipes are declared in YAML at `src/main/resources/META-INF/rewrite/*.yml`. YAML files use Maven resource filtering for `${version.camunda-8}` substitution.

Recipes are WIP — expected to work out-of-the-box only in simple scenarios.

Recipe tests share successful Maven POM lookups across test contexts through `SharedMavenPomCacheListener` (registered in `src/test/resources/META-INF/services`), while each context keeps its own cache for failed or missing lookups. Without the shared successful lookups, every `pomXml`/`buildGradle` test downloads the full dependency tree again and the suite exceeds the CI timeout. Keep new dependency-resolving tests on the default `RewriteTest` execution context so they use the shared cache.

## Patterns Module

Markdown-based migration pattern catalog. Content is organized in numbered directories (10-general, 20-client-code, 30-glue-code, 40-test-assertions).

**CI enforces catalog freshness:** `generate-catalog.js` and `generate-all-in-one.js` regenerate README.md and ALL_IN_ONE.md from the directory structure. CI runs these scripts then checks `git diff --exit-code` — if output doesn't match committed files, the build fails. Always run the generation scripts after editing pattern content.

## API-Mapping Module

React 19 + Vite SPA deployed to GitHub Pages at https://camunda.github.io/camunda-7-to-8-migration-tooling/.

Smoke tests in `api-mapping/test/smoke.test.mjs` run as part of `npm run build`, so CI and the GitHub Pages deploy run them. On CI they require Chrome/Chromium (found via `CHROME_BIN` or common install locations).

Mapping data is written as JSX, each mapping file in `src/mappings/` exports endpoint mapping arrays with rich HTML rendering via react-markdown. OpenAPI specs live in `src/openapi/`.