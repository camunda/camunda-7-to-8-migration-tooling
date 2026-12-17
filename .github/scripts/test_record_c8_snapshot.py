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

    def _snapshot(self, artifact, timestamp, build, repo_id="camunda-nexus"):
        folder = self.repo / "io" / "camunda" / artifact / "8.11.0-SNAPSHOT"
        folder.mkdir(parents=True)
        (folder / f"maven-metadata-{repo_id}.xml").write_text(
            METADATA.format(artifact=artifact, timestamp=timestamp, build=build)
        )

    def _run(self, **env):
        full_env = {
            **os.environ,
            "PATH": f"{self.bin}:{os.environ['PATH']}",
            "RECORD_DIR": str(self.record),
            "MAVEN_REPO_LOCAL": str(self.repo),
            "GITHUB_STEP_SUMMARY": str(self.summary),
            **env,
        }
        return subprocess.run(
            ["bash", str(SCRIPT)], env=full_env, capture_output=True, text=True, cwd=self.dir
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
