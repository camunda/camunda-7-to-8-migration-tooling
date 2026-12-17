#!/usr/bin/env python3
"""Tests for check_runtime_shards.py."""
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_runtime_shards as shards  # noqa: E402

REPO = Path(__file__).resolve().parents[2]
POM = shards.POM
CI = shards.CI
TEST_ROOT = shards.TEST_ROOT
QA = "io/camunda/migration/data/qa"


class GlobTest(unittest.TestCase):
    def match(self, pattern, path):
        return bool(shards.glob_to_regex(pattern).match(path))

    def test_double_star_matches_any_depth(self):
        self.assertTrue(self.match("**/runtime/**/*Test.java", f"{QA}/runtime/element/ATest.class"))
        self.assertTrue(self.match("**/runtime/**/*Test.java", f"{QA}/runtime/ATest.class"))

    def test_single_star_does_not_cross_directories(self):
        self.assertTrue(self.match("**/runtime/variables/*Test.java", f"{QA}/runtime/variables/ATest.class"))
        self.assertFalse(self.match("**/runtime/variables/*Test.java", f"{QA}/runtime/variables/interceptor/ATest.class"))

    def test_class_pattern_matches_only_that_class(self):
        self.assertTrue(self.match("**/runtime/ATest.java", f"{QA}/runtime/ATest.class"))
        self.assertFalse(self.match("**/runtime/ATest.java", f"{QA}/runtime/element/ATest.class"))
        self.assertFalse(self.match("**/runtime/ATest.java", f"{QA}/runtime/XATest.class"))

    def test_top_level_pattern(self):
        self.assertTrue(self.match("**/ArchitectureTest.java", f"{QA}/ArchitectureTest.class"))
        self.assertTrue(self.match("ArchitectureTest.java", "ArchitectureTest.class"))


class RepositoryTest(unittest.TestCase):
    def test_repository_assignment_is_consistent(self):
        self.assertEqual([], shards.check(REPO))


class SyntheticRepositoryTest(unittest.TestCase):
    """Copies the real pom and test file names, then breaks the assignment."""

    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        (self.tmp / POM).parent.mkdir(parents=True)
        shutil.copy(REPO / POM, self.tmp / POM)
        (self.tmp / CI).parent.mkdir(parents=True)
        shutil.copy(REPO / CI, self.tmp / CI)
        for path in (REPO / TEST_ROOT).rglob("*Test.java"):
            target = self.tmp / TEST_ROOT / path.relative_to(REPO / TEST_ROOT)
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text("")

    def tearDown(self):
        shutil.rmtree(self.tmp)

    def add_test(self, relative):
        path = self.tmp / TEST_ROOT / QA / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text("")

    def test_new_class_in_a_new_runtime_package_is_picked_up_exactly_once(self):
        self.add_test("runtime/brandnew/BrandNewTest.java")
        self.assertEqual([], shards.check(self.tmp))
        class_path = f"{QA}/runtime/brandnew/BrandNewTest.class"
        profiles = shards.profile_patterns(self.tmp / POM)
        selected = [n for n, p in profiles.items() if n.startswith("runtime-") and n != "runtime-only" and shards.selects(p, class_path)]
        self.assertEqual(["runtime-core"], selected)

    def test_class_selected_by_two_shards_is_reported(self):
        pom = self.tmp / POM
        text = pom.read_text()
        marker = "<id>runtime-tenant</id>"
        start = text.index(marker)
        text = text[:start] + text[start:].replace(
            "<include>**/runtime/tenant/**/*Test.java</include>",
            "<include>**/runtime/tenant/**/*Test.java</include>\n<include>**/runtime/jobtype/**/*Test.java</include>", 1)
        pom.write_text(text)
        errors = shards.check(self.tmp)
        self.assertTrue(any("runs in several shards" in e and "jobtype" in e for e in errors), errors)

    def test_class_selected_by_no_shard_is_reported(self):
        pom = self.tmp / POM
        text = pom.read_text()
        text = text.replace("<include>**/runtime/MigrationOrderedByCreateTimeTest.java</include>", "", 1)
        text = text.replace("<exclude>**/runtime/MigrationOrderedByCreateTimeTest.java</exclude>", "<exclude>**/runtime/MigrationOrderedByCreateTimeTest.java</exclude>", 1)
        pom.write_text(text)
        errors = shards.check(self.tmp)
        self.assertTrue(any("MigrationOrderedByCreateTimeTest" in e and "no shard runs it" in e for e in errors), errors)

    def test_architecture_test_must_run_in_every_shard(self):
        pom = self.tmp / POM
        text = pom.read_text()
        marker = "<id>runtime-tenant</id>"
        start = text.index(marker)
        text = text[:start] + text[start:].replace("<include>**/ArchitectureTest.java</include>", "", 1)
        pom.write_text(text)
        errors = shards.check(self.tmp)
        self.assertTrue(any("ArchitectureTest" in e and "every shard" in e for e in errors), errors)

    def test_removing_the_core_include_of_cluster_health_check_test_is_reported(self):
        pom = self.tmp / POM
        text = pom.read_text()
        include = "<include>**/qa/util/CamundaClusterHealthCheckTest.java</include>"
        start = text.index("<id>runtime-core</id>")
        end = text.index("</profile>", start)
        self.assertIn(include, text[start:end])
        pom.write_text(text[:start] + text[start:end].replace(include, "", 1) + text[end:])
        errors = shards.check(self.tmp)
        self.assertTrue(any("CamundaClusterHealthCheckTest" in e and "no shard runs it" in e for e in errors), errors)

    def test_class_run_by_a_shard_but_missing_from_runtime_only_is_reported(self):
        pom = self.tmp / POM
        text = pom.read_text()
        start = text.index("<id>runtime-only</id>")
        end = text.index("</profile>", start)
        include = "<include>**/util/MultiDbExtensionTest.java</include>"
        self.assertIn(include, text[start:end])
        pom.write_text(text[:start] + text[start:end].replace(include, "", 1) + text[end:])
        errors = shards.check(self.tmp)
        self.assertTrue(any("MultiDbExtensionTest" in e and "missing from runtime-only" in e for e in errors), errors)

    def test_shard_missing_from_the_h2_matrix_is_reported(self):
        ci = self.tmp / CI
        text = ci.read_text()
        line = "          - tenant        # runtime.tenant\n"
        self.assertIn(line, text)
        ci.write_text(text.replace(line, "", 1))
        errors = shards.check(self.tmp)
        self.assertTrue(any("runtime-tenant" in e and "it-runtime-h2" in e for e in errors), errors)

    def test_shard_missing_from_the_database_matrix_is_reported(self):
        ci = self.tmp / CI
        text = ci.read_text()
        old = "suite: [core, element, jobtype, variables, tenant, interceptor]"
        self.assertIn(old, text)
        ci.write_text(text.replace(old, "suite: [core, element, jobtype, variables, tenant]", 1))
        errors = shards.check(self.tmp)
        self.assertTrue(any("runtime-interceptor" in e and "it-runtime-db" in e for e in errors), errors)

    def test_shard_missing_from_the_nightly_matrix_is_reported(self):
        ci = self.tmp / CI
        text = ci.read_text()
        old = "runtime-tenant, runtime-interceptor, history-only"
        self.assertIn(old, text)
        ci.write_text(text.replace(old, "runtime-interceptor, history-only", 1))
        errors = shards.check(self.tmp)
        self.assertTrue(any("runtime-tenant" in e and "it-database-camunda-matrix" in e for e in errors), errors)

    def test_profile_that_ci_never_schedules_is_reported(self):
        pom = self.tmp / POM
        text = pom.read_text()
        profile = """    <profile>
      <id>runtime-unscheduled</id>
      <build><plugins><plugin>
        <artifactId>maven-surefire-plugin</artifactId>
        <configuration><includes><include>**/runtime/brandnew/**/*Test.java</include><include>**/ArchitectureTest.java</include></includes></configuration>
      </plugin></plugins></build>
    </profile>
"""
        marker = "    <profile>\n      <id>history-only</id>"
        self.assertIn(marker, text)
        pom.write_text(text.replace(marker, profile + marker, 1))
        errors = shards.check(self.tmp)
        self.assertTrue(any("runtime-unscheduled" in e and "not scheduled" in e for e in errors), errors)

    def test_matrix_entry_without_a_profile_is_reported(self):
        ci = self.tmp / CI
        text = ci.read_text()
        old = "          - interceptor   # runtime.variables.interceptor\n"
        self.assertIn(old, text)
        ci.write_text(text.replace(old, old + "          - ghost         # no such profile\n", 1))
        errors = shards.check(self.tmp)
        self.assertTrue(any("ghost" in e and "no profile" in e for e in errors), errors)


if __name__ == "__main__":
    unittest.main()
