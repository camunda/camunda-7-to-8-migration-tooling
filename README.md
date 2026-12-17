# Camunda 7 to 8 Migration Tooling

This repository contains a collection of tools to help you migrate from Camunda 7 to Camunda 8.

![Repository structure: the four tool directories data-migrator, diagram-converter, code-conversion and agentic-migration-skills with their subdirectories, plus shared root items .github, license, docs, AGENTS.md, pom.xml and .mvn](./docs/images/repo-structure.svg)

## CI Status

| Branch           | CI Status |
|------------------|-----------|
| **main**         | [![CI main](https://github.com/camunda/camunda-7-to-8-migration-tooling/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/camunda/camunda-7-to-8-migration-tooling/actions/workflows/ci.yml?query=branch%3Amain) |
| **maintenance/8.10** | [![CI maintenance/8.10](https://github.com/camunda/camunda-7-to-8-migration-tooling/actions/workflows/ci.yml/badge.svg?branch=maintenance/8.10)](https://github.com/camunda/camunda-7-to-8-migration-tooling/actions/workflows/ci.yml?query=branch%3Amaintenance%2F8.10) |
| **maintenance/0.1** | [![CI maintenance/0.1](https://github.com/camunda/camunda-7-to-8-migration-tooling/actions/workflows/ci.yml/badge.svg?branch=maintenance/0.1)](https://github.com/camunda/camunda-7-to-8-migration-tooling/actions/workflows/ci.yml?query=branch%3Amaintenance%2F0.1) |

Pull requests run the Linux jobs against the current Camunda 8 version by default; the nightly CI run covers the full matrix, including the Windows jobs and the previous Camunda 8 version. Add a `ci:` label to a pull request to opt in to more, for example `ci:windows` for the Windows jobs. The [Testing Guidelines](./docs/TESTING_GUIDELINES.md#ci-matrix-and-pull-request-labels) list all labels.

## Available Tools

### [Data Migrator](./data-migrator/)
A tool for migrating Camunda 7 process instances and related data to Camunda 8. This migrator helps organizations seamlessly transition their process instances while preserving execution state and variables ensuring minimal disruption to ongoing business processes.

Please see the official documentation for more details: [Camunda 7 to 8 Migration Guide](https://docs.camunda.io/docs/next/guides/migrating-from-camunda-7/data-migrator/).

### [Diagram Converter](./diagram-converter/)
A tool for analyzing and converting Camunda 7 models (BPMN & DMN) to Camunda 8 format. The Diagram Converter identifies migration tasks and automatically converts process models, with support for custom extensions to accommodate special requirements.

For detailed information, see the [Diagram Converter README](./diagram-converter/README.md).

### [Code Conversion](./code-conversion/)
A comprehensive toolkit for converting Camunda 7 code to Camunda 8. This module provides:

- **[Code Conversion Patterns](./code-conversion/patterns/)** - Best practices and patterns for migrating Java (Spring) client code and glue code
- **[OpenRewrite Recipes](./code-conversion/recipes/)** - Automated refactoring recipes to streamline Java code migration
- **[API Mapping WebApp](https://camunda.github.io/camunda-7-to-8-migration-tooling/)** - Interactive tool showing how Camunda 7 API endpoints map to Camunda 8

For detailed information, see the [Code Conversion README](./code-conversion/README.md).


## Documentation

- **[Camunda 7 to 8 Migration Guide](https://docs.camunda.io/docs/next/guides/migrating-from-camunda-7/)** - Official migration documentation
- **[Data Migrator Documentation](./data-migrator/README.md)** - Detailed data migrator documentation
- **[Diagram Converter Documentation](./diagram-converter/README.md)** - Model analysis and conversion tools
- **[Code Conversion Documentation](./code-conversion/README.md)** - Code conversion patterns and tools
- **[Camunda 8 Documentation](https://docs.camunda.io/)** - Official Camunda 8 documentation

## Contributing

We welcome contributions to the Data Migrator! Here's how you can help:

### Ways to Contribute

1. **Report bugs** - Create detailed issue reports
2. **Suggest features** - Propose new functionality
3. **Submit code** - Fix bugs or implement features
4. **Improve documentation** - Help others understand the tool
5. **Test and provide feedback** - Try the tool and share your experience

See our [issue tracker](https://github.com/camunda/camunda-7-to-8-migration-tooling/issues/).

### Before Contributing

1. **Read the [Contributions Guide](https://github.com/camunda/camunda-bpm-platform/blob/master/CONTRIBUTING.md)**
2. **Check existing issues** to avoid duplicates [link](https://github.com/camunda/camunda-7-to-8-migration-tooling/issues/)
3. **Discuss major changes** in an issue before implementing

### Development Guidelines

- **Follow Java coding standards** and existing code style
- **Write tests** for new functionality
- **Update documentation** when adding features
- **Use meaningful commit messages**
- **Keep changes focused** - one feature/fix per pull request

### Pre-Push Checks

Format, compile and unit-test failures are the most common reason for a red pull request run. Enable the
versioned pre-push hook once per clone to catch them locally before CI does:

```bash
git config core.hooksPath .githooks
```

For each of `diagram-converter`, `code-conversion` and `data-migrator` that your commits touch, the hook runs
a fast tier without Docker: the CI build with format check for `diagram-converter`, the recipe unit tests for
`code-conversion`, and compile plus `ArchitectureTest` for `data-migrator`. `PREPUSH_FULL=1 git push` adds the
slow Docker-based verification, `PREPUSH_DRY_RUN=1 git push` previews the commands, and `SKIP_PREPUSH=1 git push`
skips the checks with a printed warning (CI still runs them). See [AGENTS.md](./AGENTS.md#pre-push-checks) for the exact commands.

### License Headers

Every source file must contain the license header. See [license header template](./license/header.txt) for the exact format required.

### Pull Request Process

1. Fork the repository
2. Create a feature branch from `main`
3. Make your changes with tests
4. Ensure all tests pass
5. Update documentation if needed
6. Submit a pull request with a clear description

## Releasing

The `Release` GitHub Actions workflow is the supported way to publish release artifacts.

### Standard release

1. Create a `release/<version>` branch from the commit you want to release, or run from the relevant `maintenance/<line>` branch when releasing an existing maintenance line.
2. Run the `Release` workflow from that `release/<version>` or `maintenance/<line>` branch with:
   - `RELEASE_VERSION=<version>`
   - `DEVELOPMENT_VERSION=<next-version>-SNAPSHOT`
   - `IS_DRY_RUN=false`
   - `ONLY_PUSH_TO_MAVEN_CENTRAL=false`
3. The workflow now auto-publishes the validated Sonatype Central deployment, so no manual "Publish" step is required in the Central UI.
4. The workflow waits until the deployment is published and verifies that all Maven Central artifacts are available before the release succeeds.
5. After Maven Central verification, the workflow creates a draft GitHub Release with generated notes for the tag when needed, uploads and verifies these release assets, then publishes the release:
   - Data Migrator `.tar.gz` and `.zip` distributions
   - Data Migrator Cockpit plugin `.jar`
   - Code Conversion recipes `.jar`
   - Diagram Converter core, webapp, and CLI `.jar` files

   If publication fails because an expected asset is missing or differs from the built artifact, the workflow fails and any newly created release remains a draft. Customers therefore never see a published release with an incomplete asset set. A failed job can be rerun safely; it uploads only missing assets and refuses to overwrite a file with a different digest.

### Backfill Maven Central for an existing tag

If a GitHub release/tag already exists but Maven Central is missing the artifacts, rerun the `Release` workflow with:

- `RELEASE_VERSION=<existing-tag>`
- `DEVELOPMENT_VERSION=<next-version>-SNAPSHOT` (required workflow input; ignored in backfill mode)
- `IS_DRY_RUN=false`
- `ONLY_PUSH_TO_MAVEN_CENTRAL=true`

Run the workflow from the current `maintenance/0.2` branch so it uses the fixed publication workflow, not the old workflow definition stored in the release tag. This mode skips `release:prepare`, checks out the release tag, rebuilds the artifacts from that source, and publishes them to Maven Central only.
It performs the same publication verification and fails if any expected artifact is still unavailable after the Central propagation timeout. It does not create, modify, or publish GitHub Release assets.

## License

The source files in this repository are made available under the [Camunda License Version 1.0](./CAMUNDA-LICENSE-1.0.txt).

---

## Additional Resources

- **[Camunda 8 Documentation](https://docs.camunda.io/)** - Official Camunda 8 documentation
- **[Migration Guide](https://docs.camunda.io/docs/next/guides/migrating-from-camunda-7/)** - General migration guidance
- **[Migration Analyzer](https://migration-analyzer.consulting-sandbox.camunda.cloud/)** - Tool for migrating BPMN models
- **[Community Forum](https://forum.camunda.io/)** - Get help from the community
- **[GitHub Issues](https://github.com/camunda/camunda-bpm-platform/issues)** - Report bugs and request features in the issue tracker

