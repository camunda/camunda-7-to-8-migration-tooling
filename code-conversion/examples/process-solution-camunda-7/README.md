# Process Solution Camunda 7 Example

This module contains a small Camunda 7 process solution that is used as **input** for the OpenRewrite-based code conversion recipes from the `code-conversion/recipes` module.

## How to Run the Migration

1. Build the recipes module:

```bash
cd code-conversion
mvn -pl recipes install -DskipTests
```

2. Build this example module:

```bash
cd code-conversion/examples/process-solution-camunda-7
mvn compile
```

3. Run the code conversion recipes on this module:

```bash
cd code-conversion/examples/process-solution-camunda-7
mvn rewrite:run
```

> The `rewrite:run` goal uses the recipes configured in this module's `pom.xml`. You can override them with `-DactiveRecipes=...` when needed.

The default migration target is Spring Boot 3.5.18 (Spring Framework 6.2.21) with the Camunda Spring Boot 3 starter. To target Spring Boot 4.0.10 (Spring Framework 7.0.11), activate the Maven profile:

```bash
mvn -Pcamunda-sb4 rewrite:run
```

The profile sets the Spring Boot BOM and Maven plugin to 4.0.10, and aligns the inherited Spring Framework dependency pins with each Boot version. The shared prepare recipes detect that BOM and select the matching Camunda Spring Boot starter and process-test dependency. Spring Boot 4 migrations may also require manual Jackson 3 updates; the recipes do not automatically migrate application code that depends on Jackson 2 APIs.

## What to Expect in the Console Output

When you run `mvn rewrite:run`, Maven / OpenRewrite will:

- Print which recipes are active and how many source files are being scanned.
- Show a short summary if changes are made (for example, that files were updated or that a recipe produced results).
- If no matching patterns are found for the active recipes, you may see a message indicating that there are no results / no changes to apply.

After the run completes, inspect the changes using your IDE or `git diff` to see how the Camunda 7 example code was transformed.
