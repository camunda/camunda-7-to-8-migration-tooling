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

This example targets Spring Boot 4.2.1 (Spring Framework 7.1.1) with the Camunda Spring Boot starter. The module imports the Spring Boot 4.2.1 BOM, sets the Spring Boot Maven plugin to the same version, and aligns the inherited Spring Framework dependency pins with that Boot version. The shared prepare recipes detect the imported BOM and select the matching Camunda Spring Boot starter. The client migration recipes use the same detection to select the matching process-test dependency.

The example does not offer a Spring Boot 3 target yet: no published Spring Boot 3.5.x release satisfies the repository's dependency security rules. Spring Boot 4 migrations may also require manual Jackson 3 updates; the recipes do not automatically migrate application code that depends on Jackson 2 APIs.

## What to Expect in the Console Output

When you run `mvn rewrite:run`, Maven / OpenRewrite will:

- Print which recipes are active and how many source files are being scanned.
- Show a short summary if changes are made (for example, that files were updated or that a recipe produced results).
- If no matching patterns are found for the active recipes, you may see a message indicating that there are no results / no changes to apply.

After the run completes, inspect the changes using your IDE or `git diff` to see how the Camunda 7 example code was transformed.
