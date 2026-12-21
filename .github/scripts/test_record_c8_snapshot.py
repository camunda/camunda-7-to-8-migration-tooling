"""Tests for .github/actions/record-c8-snapshot/record-c8-snapshot.sh.

The script runs against a stub `mvn` on PATH and a temporary local Maven repository, so what it
records, and that it never fails the job, can be checked without network access or a Camunda 8
snapshot. Requires bash, GNU coreutils and sed.

Run with: python3 .github/scripts/test_record_c8_snapshot.py
"""

import os
import stat
import subprocess
import tempfile
import unittest
from pathlib import Path

SCRIPT = (
    Path(__file__).resolve().parents[1]
    / "actions"
    / "record-c8-snapshot"
    / "record-c8-snapshot.sh"
)

TREE = """\
io.camunda:data-migrator-core:jar:8.11.0-SNAPSHOT
+- io.camunda:camunda-db-rdbms:jar:8.11.0-SNAPSHOT:compile
|  \\- org.mybatis:mybatis:jar:3.5.20:compile
+- io.camunda:camunda-db-rdbms-schema:jar:8.11.0-SNAPSHOT:compile
+- io.camunda:zeebe-test-container:jar:tests:8.11.0-SNAPSHOT:test
+- io.camunda:camunda-client-java:jar:8.10.2:compile
\\- org.mybatis:mybatis-spring:jar:4.1.0:compile
"""

METADATA = """\
<metadata>
  <groupId>io.camunda</groupId>
  <artifactId>{artifact}</artifactId>
  <version>8.11.0-SNAPSHOT</version>
  <versioning>
    <snapshot>
      <timestamp>{timestamp}</timestamp>
      <buildNumber>{build}</buildNumber>
    </snapshot>
    <lastUpdated>20261201000000</lastUpdated>
  </versioning>
</metadata>
"""


class RecordC8SnapshotTest(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self._tmp.name)
        self.bin = self.dir / "bin"
        self.bin.mkdir()
        self.repo = self.dir / "repo"
        self.record = self.dir / "record"
        self.summary = self.dir / "summary.md"
        self.mvn_args = self.dir / "mvn-args"
        # Writes STUB_TREE to the -DoutputFile path like dependency:tree, then exits STUB_MVN_STATUS.
        self._stub(
            "mvn",
            f'echo "$*" > "{self.mvn_args}"\n'
            'for a in "$@"; do case "$a" in -DoutputFile=*) out="${a#-DoutputFile=}" ;; esac; done\n'
            '[ -z "${STUB_TREE:-}" ] || printf "%s" "$STUB_TREE" >> "$out"\n'
            'exit "${STUB_MVN_STATUS:-0}"',
        )

    def tearDown(self):
        self._tmp.cleanup()

    def _stub(self, name, body):
        path = self.bin / name
        path.write_text("#!/usr/bin/env bash\n" + body + "\n")
        path.chmod(path.stat().st_mode | stat.S_IEXEC)

    def _snapshot(self, artifact, timestamp, build, repo_id="camunda-nexus", versions=None):
        """Writes snapshot metadata. `versions` adds per-artifact <snapshotVersion> entries as
        (extension, classifier, "timestamp-build") tuples, like Maven's deploy writes them."""
        folder = self.repo / "io" / "camunda" / artifact / "8.11.0-SNAPSHOT"
        folder.mkdir(parents=True)
        text = METADATA.format(artifact=artifact, timestamp=timestamp, build=build)
        if versions:
            entries = "".join(
                "      <snapshotVersion>\n"
                + (f"        <classifier>{classifier}</classifier>\n" if classifier else "")
                + f"        <extension>{extension}</extension>\n"
                f"        <value>8.11.0-{value}</value>\n"
                "        <updated>20261217043012</updated>\n"
                "      </snapshotVersion>\n"
                for extension, classifier, value in versions
            )
            text = text.replace(
                "  </versioning>", f"    <snapshotVersions>\n{entries}    </snapshotVersions>\n  </versioning>"
            )
        (folder / f"maven-metadata-{repo_id}.xml").write_text(text)

    def _pom(self, artifact, body, version="8.11.0-SNAPSHOT"):
        """Writes a resolved io.camunda POM into the local repository."""
        folder = self.repo / "io" / "camunda" / artifact / version
        folder.mkdir(parents=True, exist_ok=True)
        (folder / f"{artifact}-{version}.pom").write_text(
            '<project xmlns="http://maven.apache.org/POM/4.0.0">'
            f"<groupId>io.camunda</groupId><artifactId>{artifact}</artifactId>"
            f"<version>{version}</version>{body}</project>"
        )

    def _project(self, pom):
        project = self.dir / "project"
        project.mkdir(exist_ok=True)
        (project / "pom.xml").write_text(f'<project xmlns="http://maven.apache.org/POM/4.0.0">{pom}</project>')
        return project

    def _run(self, cwd=None, **env):
        full_env = {
            **os.environ,
            "PATH": f"{self.bin}:{os.environ['PATH']}",
            "RECORD_DIR": str(self.record),
            "MAVEN_REPO_LOCAL": str(self.repo),
            "GITHUB_STEP_SUMMARY": str(self.summary),
            **env,
        }
        return subprocess.run(
            ["bash", str(SCRIPT)], env=full_env, capture_output=True, text=True, cwd=cwd or self.dir
        )

    def test_records_snapshot_builds_and_mybatis_versions(self):
        self._snapshot("camunda-db-rdbms", "20261217.043012", "321")
        self._snapshot("camunda-db-rdbms-schema", "20261217.043055", "322")
        self._snapshot("zeebe-test-container", "20261216.200000", "99")
        result = self._run(STUB_TREE=TREE, MAVEN_ARGS_EXTRA="-Pintegration,runtime-core -Dc8.api=current")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertNotIn("::warning::", result.stdout)
        report = (self.record / "c8-snapshot-record.md").read_text()
        self.assertEqual(report, self.summary.read_text())
        for expected in (
            "org.mybatis:mybatis:3.5.20",
            "org.mybatis:mybatis-spring:4.1.0",
            "20261217.043012",
            "20261217.043055",
            "20261216.200000",
            "camunda-nexus",
            "(3 artifacts)",
            "-Pintegration,runtime-core -Dc8.api=current",
        ):
            self.assertIn(expected, report)
        # A release version and the reactor module are not snapshot rows.
        self.assertNotIn("camunda-client-java:", report.split("<details>")[0])
        self.assertNotIn("data-migrator-core:", report.split("<details>")[0])
        # The dependency tree itself is kept verbatim.
        self.assertIn("|  \\- org.mybatis:mybatis:jar:3.5.20:compile", report)
        self.assertEqual((self.record / "dependency-tree.txt").read_text(), TREE)
        args = self.mvn_args.read_text()
        for expected in ("dependency:tree", "-Dincludes=org.mybatis,io.camunda", "-Pintegration,runtime-core"):
            self.assertIn(expected, args)

    def test_reports_the_build_of_the_resolved_extension_and_classifier(self):
        # The top-level <snapshot> (20261217.043012-322) is the latest deploy of any file. The main
        # jar, its pom and the tests jar can each be at another build, so the report must use the
        # <snapshotVersion> that matches what the dependency tree resolved.
        self._snapshot(
            "camunda-db-rdbms",
            "20261217.043012",
            "322",
            versions=[
                ("jar", None, "20261217.043012-322"),
                ("pom", None, "20261217.043012-322"),
                ("jar", "tests", "20261216.200000-99"),
            ],
        )
        self._snapshot(
            "zeebe-test-container",
            "20261217.043012",
            "322",
            versions=[("jar", "tests", "20261216.200000-99"), ("jar", None, "20261217.043012-322")],
        )
        tree = (
            "io.camunda:data-migrator-core:jar:8.11.0-SNAPSHOT\n"
            "+- io.camunda:camunda-db-rdbms:jar:tests:8.11.0-SNAPSHOT:test\n"
            "+- io.camunda:camunda-db-rdbms:jar:8.11.0-SNAPSHOT:compile\n"
            "+- io.camunda:zeebe-test-container:test-jar:8.11.0-SNAPSHOT:test\n"
            "\\- org.mybatis:mybatis:jar:3.5.20:compile\n"
        )
        result = self._run(STUB_TREE=tree)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertNotIn("::warning::", result.stdout)
        rows = {
            line.split()[0]: line.split()
            for line in (self.record / "resolved-snapshots.txt").read_text().splitlines()[1:]
        }
        self.assertEqual(rows["io.camunda:camunda-db-rdbms"][2:4], ["20261217.043012", "322"])
        self.assertEqual(rows["io.camunda:camunda-db-rdbms:tests"][2:4], ["20261216.200000", "99"])
        # A test-jar dependency is the jar with the tests classifier.
        self.assertEqual(rows["io.camunda:zeebe-test-container:tests"][2:4], ["20261216.200000", "99"])

    def test_records_the_pom_build_of_a_dependency_when_it_differs_from_the_jar_build(self):
        # Maven resolves the POM of every dependency to get its dependency graph, and the POM can be
        # at another build than the jar, so a jar-only row hides the build that supplied the graph.
        self._snapshot(
            "camunda-db-rdbms",
            "20261217.043012",
            "322",
            versions=[("jar", None, "20261217.043012-322"), ("pom", None, "20261217.041500-320")],
        )
        # Same build for jar and pom: one row is enough, the pom row would only repeat it.
        self._snapshot(
            "camunda-db-rdbms-schema",
            "20261217.043012",
            "322",
            versions=[("jar", None, "20261217.043012-322"), ("pom", None, "20261217.043012-322")],
        )
        # A classifier jar and the main jar share one pom: it is recorded once.
        self._snapshot(
            "zeebe-test-container",
            "20261217.043012",
            "322",
            versions=[
                ("jar", None, "20261217.043012-322"),
                ("jar", "tests", "20261216.200000-99"),
                ("pom", None, "20261217.000000-321"),
            ],
        )
        tree = (
            "io.camunda:data-migrator-core:jar:8.11.0-SNAPSHOT\n"
            "+- io.camunda:camunda-db-rdbms:jar:8.11.0-SNAPSHOT:compile\n"
            "+- io.camunda:camunda-db-rdbms-schema:jar:8.11.0-SNAPSHOT:compile\n"
            "+- io.camunda:zeebe-test-container:jar:8.11.0-SNAPSHOT:test\n"
            "+- io.camunda:zeebe-test-container:jar:tests:8.11.0-SNAPSHOT:test\n"
            "\\- org.mybatis:mybatis:jar:3.5.20:compile\n"
        )
        result = self._run(STUB_TREE=tree)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertNotIn("::warning::", result.stdout)
        lines = (self.record / "resolved-snapshots.txt").read_text().splitlines()[1:]
        rows = [line.split("\t")[:4] for line in lines]
        self.assertEqual(
            sorted((label, ts, build) for label, _, ts, build in rows),
            [
                ("io.camunda:camunda-db-rdbms", "20261217.043012", "322"),
                ("io.camunda:camunda-db-rdbms (pom)", "20261217.041500", "320"),
                ("io.camunda:camunda-db-rdbms-schema", "20261217.043012", "322"),
                ("io.camunda:zeebe-test-container", "20261217.043012", "322"),
                ("io.camunda:zeebe-test-container (pom)", "20261217.000000", "321"),
                ("io.camunda:zeebe-test-container:tests", "20261216.200000", "99"),
            ],
        )

    def test_missing_snapshot_version_for_the_resolved_file_is_not_attributed_to_another_build(self):
        self._snapshot(
            "camunda-db-rdbms", "20261217.043012", "322", versions=[("jar", None, "20261217.043012-322")]
        )
        result = self._run(STUB_TREE="io.camunda:camunda-db-rdbms:jar:tests:8.11.0-SNAPSHOT:test\n")
        self.assertEqual(result.returncode, 0, result.stderr)
        rows = (self.record / "resolved-snapshots.txt").read_text().splitlines()[1:]
        self.assertEqual(len(rows), 1)
        self.assertIn("unknown", rows[0])
        self.assertNotIn("20261217.043012", rows[0])

    def test_records_parent_and_imported_bom_snapshots_that_the_tree_does_not_list(self):
        # zeebe-parent is imported as a BOM by the project (as data-migrator/distro does), so it
        # is not in `dependency:tree`. It has a parent of its own, and camunda-db-rdbms (in the tree)
        # has zeebe-parent as its parent.
        project = self._project(
            "<properties><version.camunda-8>8.11.0-SNAPSHOT</version.camunda-8></properties>"
            "<dependencyManagement><dependencies><dependency>"
            "<groupId>io.camunda</groupId><artifactId>zeebe-parent</artifactId>"
            "<version>${version.camunda-8}</version><type>pom</type><scope>import</scope>"
            "</dependency></dependencies></dependencyManagement>"
        )
        self._snapshot(
            "zeebe-parent", "20261217.043012", "322", versions=[("pom", None, "20261217.041500-320")]
        )
        self._pom(
            "zeebe-parent",
            "<parent><groupId>io.camunda</groupId><artifactId>camunda-parent</artifactId>"
            "<version>${project.version}</version></parent>",
        )
        self._snapshot(
            "camunda-parent", "20261217.043012", "322", versions=[("pom", None, "20261217.040000-318")]
        )
        self._snapshot(
            "camunda-db-rdbms",
            "20261217.043012",
            "322",
            versions=[("jar", None, "20261217.043012-322"), ("pom", None, "20261217.043012-322")],
        )
        self._pom(
            "camunda-db-rdbms",
            "<parent><groupId>io.camunda</groupId><artifactId>other-parent</artifactId>"
            "<version>8.11.0-SNAPSHOT</version></parent>",
        )
        self._snapshot(
            "other-parent", "20261217.043012", "322", versions=[("pom", None, "20261217.035900-317")]
        )
        tree = (
            "io.camunda:data-migrator-core:jar:8.11.0-SNAPSHOT\n"
            "+- io.camunda:camunda-db-rdbms:jar:8.11.0-SNAPSHOT:compile\n"
            "\\- org.mybatis:mybatis:jar:3.5.20:compile\n"
        )
        result = self._run(cwd=project, STUB_TREE=tree)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertNotIn("::warning::", result.stdout)
        rows = {
            line.split("\t")[0]: line.split("\t")[2:4]
            for line in (self.record / "resolved-snapshots.txt").read_text().splitlines()[1:]
        }
        self.assertEqual(rows["io.camunda:camunda-db-rdbms"], ["20261217.043012", "322"])
        self.assertEqual(rows["io.camunda:zeebe-parent (pom)"], ["20261217.041500", "320"])
        self.assertEqual(rows["io.camunda:camunda-parent (pom)"], ["20261217.040000", "318"])
        self.assertEqual(rows["io.camunda:other-parent (pom)"], ["20261217.035900", "317"])

    def test_version_property_defined_in_the_aggregator_above_the_working_directory(self):
        # CI runs Maven in data-migrator, and version.camunda-8 is defined in the root pom.xml.
        (self.dir / "pom.xml").write_text(
            '<project xmlns="http://maven.apache.org/POM/4.0.0">'
            "<properties><version.camunda-8>8.11.0-SNAPSHOT</version.camunda-8></properties></project>"
        )
        module = self.dir / "module"
        module.mkdir()
        (module / "pom.xml").write_text(
            '<project xmlns="http://maven.apache.org/POM/4.0.0">'
            "<dependencyManagement><dependencies><dependency>"
            "<groupId>io.camunda</groupId><artifactId>zeebe-parent</artifactId>"
            "<version>${version.camunda-8}</version><type>pom</type><scope>import</scope>"
            "</dependency></dependencies></dependencyManagement></project>"
        )
        self._snapshot("zeebe-parent", "20261217.043012", "322", versions=[("pom", None, "20261217.041500-320")])
        result = self._run(cwd=module, STUB_TREE=TREE)
        self.assertEqual(result.returncode, 0, result.stderr)
        rows = (self.record / "resolved-snapshots.txt").read_text()
        self.assertIn("io.camunda:zeebe-parent (pom)\t8.11.0-SNAPSHOT\t20261217.041500\t320", rows)

    def test_bom_pinned_to_a_release_by_a_version_override_is_not_a_snapshot_row(self):
        project = self._project(
            "<properties><version.camunda-8>8.11.0-SNAPSHOT</version.camunda-8></properties>"
            "<dependencyManagement><dependencies><dependency>"
            "<groupId>io.camunda</groupId><artifactId>zeebe-parent</artifactId>"
            "<version>${version.camunda-8}</version><type>pom</type><scope>import</scope>"
            "</dependency></dependencies></dependencyManagement>"
        )
        self._snapshot("zeebe-parent", "20261217.043012", "322", versions=[("pom", None, "20261217.041500-320")])
        result = self._run(cwd=project, STUB_TREE=TREE, MAVEN_ARGS_EXTRA="-Dversion.camunda-8=8.10.2")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertNotIn("zeebe-parent", (self.record / "resolved-snapshots.txt").read_text())

    def test_maven_failure_never_fails_the_job(self):
        result = self._run(STUB_TREE="", STUB_MVN_STATUS="1")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("::warning::mvn dependency:tree exited with status 1", result.stdout)
        report = (self.record / "c8-snapshot-record.md").read_text()
        self.assertIn("Problems recording:", report)
        self.assertIn("exited with status 1", report)

    def test_missing_snapshot_metadata_is_a_visible_notice(self):
        result = self._run(STUB_TREE=TREE)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("::notice::No remote io.camunda SNAPSHOT metadata", result.stdout)
        self.assertNotIn("::warning::", result.stdout)
        self.assertIn("(0 artifacts)", (self.record / "c8-snapshot-record.md").read_text())

    def test_local_metadata_is_not_reported_as_a_remote_snapshot(self):
        self._snapshot("camunda-db-rdbms", "20261217.043012", "321", repo_id="local")
        result = self._run(STUB_TREE=TREE)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("(0 artifacts)", (self.record / "c8-snapshot-record.md").read_text())

    def test_runs_without_a_job_summary(self):
        self._snapshot("camunda-db-rdbms", "20261217.043012", "321")
        result = self._run(STUB_TREE=TREE, GITHUB_STEP_SUMMARY="")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertFalse(self.summary.exists())
        self.assertTrue((self.record / "c8-snapshot-record.md").exists())


if __name__ == "__main__":
    unittest.main()
