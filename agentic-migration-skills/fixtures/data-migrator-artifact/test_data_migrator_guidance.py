import json
import re
import unittest
from pathlib import Path


REPO_ROOT = Path(__file__).resolve().parents[3]
SKILL_PATH = REPO_ROOT / "agentic-migration-skills/skills/migrate-c7-to-c8-code/SKILL.md"
DATA_PATH = (
    REPO_ROOT
    / "agentic-migration-skills/skills/migrate-c7-to-c8-code/references/data-migration.md"
)
INTERVIEW_PATH = (
    REPO_ROOT
    / "agentic-migration-skills/skills/migrate-c7-to-c8-code/references/interview-questions.md"
)
VALIDATION_PATH = (
    REPO_ROOT
    / "agentic-migration-skills/skills/migrate-c7-to-c8-code/references/validation-evidence.md"
)
READINESS_PATH = (
    REPO_ROOT
    / "agentic-migration-skills/skills/migrate-c7-to-c8-code/references/project-readiness.md"
)
README_PATH = REPO_ROOT / "agentic-migration-skills/README.md"
PLUGIN_PATH = REPO_ROOT / "agentic-migration-skills/plugin.json"


def normalized(path):
    return " ".join(path.read_text(encoding="utf-8").lower().split())


class DataMigratorGuidanceTest(unittest.TestCase):
    def test_data_only_scope_does_not_require_local_code_or_models(self):
        skill = normalized(SKILL_PATH)
        interview = normalized(INTERVIEW_PATH)
        validation = normalized(VALIDATION_PATH)
        readiness = normalized(READINESS_PATH)

        self.assertIn(
            "accepts a data-only request even when the project has no local code or model files",
            skill,
        )
        self.assertIn("for data-only scope, do not initialize the code/model validation gate", skill)
        self.assertIn("do not claim an overall `ready` result", skill)
        self.assertIn("for code or models scope", skill)
        self.assertIn("any combination of code, models, and data", interview)
        self.assertIn("do not infer modes from a general request", interview)
        self.assertIn("preserve every explicit data selection", interview)
        self.assertIn("for data-only scope, do not initialize this gate", validation)
        self.assertIn("set application readiness to `not assessed`", readiness)

    def test_target_release_series_and_mode_limits_are_explicit(self):
        guidance = DATA_PATH.read_text(encoding="utf-8")
        for target, series in (("8.8", "0.2.x"), ("8.9", "0.3.x"), ("8.10", "8.10.x")):
            with self.subTest(target=target):
                self.assertRegex(
                    guidance,
                    rf"(?m)^\|\s*{re.escape(target)}\s*\|\s*{re.escape(series)}\s*\|",
                )

        normalized_guidance = normalized(DATA_PATH)
        self.assertIn("history is experimental and not for production", normalized_guidance)
        self.assertIn("identity is unavailable", normalized_guidance)
        self.assertIn("unsupported authorizations may be skipped", normalized_guidance)
        self.assertIn("saas targets for runtime only", normalized(DATA_PATH))

    def test_java_preflight_runs_before_release_resolution(self):
        guidance = normalized(DATA_PATH)
        java_check = guidance.index("## 2. check java before resolving or downloading a release")
        release_lookup = guidance.index("## 3. resolve and verify the published release")

        self.assertLess(java_check, release_lookup)
        self.assertIn("requires java 21 or later", guidance)
        self.assertIn("stops the data phase before it checks release metadata", guidance)
        self.assertIn("does not install java", guidance)

    def test_release_archive_uses_published_distribution_and_launcher(self):
        guidance = normalized(DATA_PATH)

        self.assertIn("camunda-7-to-8-data-migrator-parent", guidance)
        self.assertIn("maven-metadata.xml", guidance)
        self.assertIn("camunda-7-to-8-migration-tooling/releases", guidance)
        self.assertIn("camunda-7-to-8-data-migrator-<release-tag>.tar.gz", guidance)
        self.assertIn("camunda-7-to-8-data-migrator-<release-tag>.zip", guidance)
        self.assertIn("does not build, package, or repackage", guidance)
        self.assertIn("does not run the internal jar directly", guidance)
        self.assertIn("start.sh --runtime", guidance)
        self.assertIn("start.bat --identity", guidance)
        self.assertIn("rejects absolute paths, `..` path segments", guidance)
        self.assertIn("does not extract over it", guidance)

    def test_preconditions_approval_and_report_protect_the_data_phase(self):
        guidance = normalized(DATA_PATH)

        self.assertIn("camunda 7 is stopped and camunda 8 is running", guidance)
        self.assertIn("history and identity require a self-managed camunda 8 target", guidance)
        self.assertIn("blank start event", guidance)
        self.assertIn("end execution listener of type `migrator`", guidance)
        self.assertIn("a separate canceled history record", guidance)
        self.assertIn("runs no migration mode until the user approves this plan", guidance)
        self.assertIn("if the configuration is missing or invalid, the skill stops", guidance)
        self.assertIn("never records passwords, tokens, or credential values", guidance)
        self.assertIn("never uses `--retry-skipped` without the user's explicit approval", guidance)
        self.assertIn("a nonzero launcher exit keeps the data phase incomplete", guidance)

    def test_readme_and_plugin_manifest_list_data_migration(self):
        readme = normalized(README_PATH)
        plugin = json.loads(PLUGIN_PATH.read_text(encoding="utf-8"))

        self.assertIn("data-only", readme)
        self.assertIn("published data migrator", readme)
        self.assertIn("data migration reference", readme)
        self.assertIn("data-migrator", plugin["keywords"])
        self.assertIn("runtime, history, and identity data", plugin["description"])


if __name__ == "__main__":
    unittest.main()
