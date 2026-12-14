# Data Migrator Artifact Guidance

This fixture covers issue #1659. It checks the skill's guidance for selecting a compatible
published Data Migrator, validating Java 21 or later, and running only user-approved modes.

## Run the guidance regression

From the repository root, run:

```bash
python3 agentic-migration-skills/fixtures/data-migrator-artifact/test_data_migrator_guidance.py
```

The test reads the skill, its Data Migration reference, the interview questions, and the plugin
manifest. It does not access GitHub, download an archive, or run a Camunda migration.

## Check the workflow

1. Select Data only without local Java source or model files. The skill must ask for the modes and
   must not block on code/model prerequisites.
2. Select Java 20 or no Java. The skill must stop before release lookup and request Java 21 or later.
3. Select target 8.10. The skill must use a published 8.10.x release and its matching archive, not a
   release from another target series.
4. Select Identity for target 8.8. The skill must explain that Identity is unavailable and stop
   before launching the migrator.
5. Select Runtime and History for an active Camunda 7 instance. The skill must explain the separate
   runtime and history records and obtain approval before launch.
6. Confirm the plan. The skill must run only selected flags through the extracted `start.sh` or
   `start.bat` launcher and report the result without credentials.
