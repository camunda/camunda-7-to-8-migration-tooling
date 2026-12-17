"""Tests for .github/actions/configure-docker-registry-mirror/configure-registry-mirror.sh.

The script runs against stub `sudo`, `systemctl`, `docker`, `dockerd` and `curl` commands on PATH
and a temporary daemon.json, so what it would write and whether it would restart the daemon can be
checked without touching the real Docker daemon. Requires bash and jq.

Run with: python3 .github/scripts/test_configure_registry_mirror.py
"""

import json
import os
import stat
import subprocess
import tempfile
import unittest
from pathlib import Path

SCRIPT = (
    Path(__file__).resolve().parents[1]
    / "actions"
    / "configure-docker-registry-mirror"
    / "configure-registry-mirror.sh"
)
MIRROR = "https://mirror.gcr.io"
HUB_DIGEST = "sha256:" + "a" * 64
STALE_DIGEST = "sha256:" + "b" * 64


class ConfigureRegistryMirrorTest(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self._tmp.name)
        self.bin = self.dir / "bin"
        self.bin.mkdir()
        self.daemon_json = self.dir / "etc" / "docker" / "daemon.json"
        self.restart_log = self.dir / "restarts"
        self.curl_log = self.dir / "curl"
        self._stub("sudo", '[ "$1" = -n ] && shift; [ -z "${STUB_NO_SUDO:-}" ] || exit 1; exec "$@"')
        # STUB_RESTART_FAILS restarts fail before one succeeds.
        self._stub(
            "systemctl",
            'if [ "$1" = is-active ]; then [ -z "${STUB_NOT_SYSTEMD:-}" ]; exit; fi\n'
            f'echo "$*" >> "{self.restart_log}"; '
            f'[ "$(wc -l < "{self.restart_log}")" -gt "${{STUB_RESTART_FAILS:-0}}" ]',
        )
        self._stub("dockerd", '[ "$1" = --validate ] && [ -s "$3" ] && [ -z "${STUB_INVALID:-}" ]')
        self._stub(
            "docker",
            'case "$1" in\n'
            '  ps) [ -z "${STUB_PS_FAILS:-}" ] || exit 1; printf "%s" "${STUB_RUNNING:-}" ;;\n'
            '  *) [ -z "${STUB_DOCKER_DOWN:-}" ] || exit 1; echo "docker $*" ;;\n'
            "esac",
        )
        # Docker Hub serves STUB_HUB_DIGEST unless STUB_HUB_FAILS; the mirror answers
        # STUB_MIRROR_STATUS (default 200) with STUB_MIRROR_DIGEST (default Docker Hub's).
        self._stub(
            "curl",
            f'url="${{!#}}"; echo "$url" >> "{self.curl_log}"\n'
            'case "$url" in\n'
            '  https://auth.docker.io/*) [ -z "${STUB_HUB_FAILS:-}" ] || exit 22; echo \'{"token":"t"}\' ;;\n'
            '  https://registry-1.docker.io/*) printf "HTTP/1.1 200 OK\\r\\nDocker-Content-Digest: %s\\r\\n" "$STUB_HUB_DIGEST" ;;\n'
            '  *) printf "HTTP/2 %s\\r\\n" "${STUB_MIRROR_STATUS:-200}"\n'
            '     [ "${STUB_MIRROR_STATUS:-200}" != 200 ] || printf "docker-content-digest: %s\\r\\n" "${STUB_MIRROR_DIGEST:-$STUB_HUB_DIGEST}" ;;\n'
            "esac",
        )

    def tearDown(self):
        self._tmp.cleanup()

    def _stub(self, name, body):
        path = self.bin / name
        path.write_text(f"#!/usr/bin/env bash\n{body}\n")
        path.chmod(0o755)

    def run_script(self, **env):
        full_env = {
            "PATH": f"{self.bin}:{os.environ['PATH']}",
            "RUNNER_OS": "Linux",
            "REGISTRY_MIRROR": MIRROR,
            "DOCKER_DAEMON_JSON": str(self.daemon_json),
            "STUB_HUB_DIGEST": HUB_DIGEST,
            **env,
        }
        return subprocess.run(["bash", str(SCRIPT)], env=full_env, capture_output=True, text=True)

    def restarts(self):
        return self.restart_log.read_text().strip() if self.restart_log.exists() else ""

    def config(self):
        return json.loads(self.daemon_json.read_text())

    def mode(self):
        return stat.S_IMODE(self.daemon_json.stat().st_mode)

    def write_config(self, content, mode=0o644):
        self.daemon_json.parent.mkdir(parents=True, exist_ok=True)
        self.daemon_json.write_text(content)
        self.daemon_json.chmod(mode)

    def test_creates_daemon_json_with_the_mirror_and_restarts_docker(self):
        r = self.run_script()
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertEqual(self.config(), {"registry-mirrors": [MIRROR]})
        self.assertEqual(self.mode(), 0o644)
        self.assertEqual(self.restarts(), "restart docker")
        self.assertIn("docker info", r.stdout)

    def test_keeps_existing_settings_and_mirrors_putting_the_new_mirror_first(self):
        self.write_config(
            json.dumps(
                {
                    "exec-opts": ["native.cgroupdriver=cgroupfs"],
                    "registry-mirrors": ["https://other.example"],
                }
            )
        )
        r = self.run_script()
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertEqual(
            self.config(),
            {
                "exec-opts": ["native.cgroupdriver=cgroupfs"],
                "registry-mirrors": [MIRROR, "https://other.example"],
            },
        )

    def test_does_not_restart_docker_when_the_mirror_is_already_configured(self):
        self.write_config(json.dumps({"registry-mirrors": [MIRROR]}))
        r = self.run_script()
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertEqual(self.restarts(), "")

    def test_leaves_docker_alone_and_falls_back_to_docker_hub(self):
        for why, env in [
            ("the input is empty", {"REGISTRY_MIRROR": ""}),
            ("the runner is not Linux", {"RUNNER_OS": "Windows"}),
            ("the input is not a URL", {"REGISTRY_MIRROR": "mirror.gcr.io; rm -rf /"}),
            ("the input is a malformed URL", {"REGISTRY_MIRROR": "https://[broken"}),
            ("dockerd rejects the configuration", {"STUB_INVALID": "1"}),
            ("passwordless sudo is unavailable", {"STUB_NO_SUDO": "1"}),
            ("containers are already running", {"STUB_RUNNING": "abc123\n"}),
            ("running containers cannot be listed", {"STUB_PS_FAILS": "1"}),
            ("Docker is not managed by systemd", {"STUB_NOT_SYSTEMD": "1"}),
        ]:
            with self.subTest(why):
                r = self.run_script(**env)
                self.assertEqual(r.returncode, 0, r.stderr)
                self.assertFalse(self.daemon_json.exists(), "daemon.json should not be written")
                self.assertEqual(self.restarts(), "")

    def test_keeps_the_mode_of_an_existing_daemon_json(self):
        self.write_config(json.dumps({"proxies": {"http-proxy": "http://u:p@proxy"}}), 0o600)
        r = self.run_script()
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertEqual(self.mode(), 0o600)
        self.assertEqual(self.config()["registry-mirrors"], [MIRROR])
        self.assertEqual(
            os.listdir(self.daemon_json.parent), ["daemon.json"], "no temporary file is left behind"
        )

    def test_restores_the_previous_configuration_when_docker_will_not_restart(self):
        original = {"log-level": "warn"}
        self.write_config(json.dumps(original))
        r = self.run_script(STUB_RESTART_FAILS="1")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("::warning::Docker did not restart", r.stdout)
        self.assertEqual(self.config(), original)
        self.assertEqual(self.restarts(), "restart docker\nrestart docker")

    def test_removes_a_daemon_json_it_created_when_docker_will_not_restart(self):
        r = self.run_script(STUB_RESTART_FAILS="1")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertFalse(self.daemon_json.exists())

    def test_continues_when_the_rollback_restart_fails_but_docker_is_running(self):
        r = self.run_script(STUB_RESTART_FAILS="2")
        self.assertEqual(r.returncode, 0, r.stderr)

    def test_fails_when_docker_is_down_even_with_its_previous_configuration(self):
        r = self.run_script(STUB_RESTART_FAILS="2", STUB_DOCKER_DOWN="1")
        self.assertNotEqual(r.returncode, 0)
        self.assertIn("::error::Docker is not running", r.stdout)

    def test_warns_instead_of_failing_on_an_invalid_daemon_json(self):
        self.write_config("{ not json")
        r = self.run_script()
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertRegex(r.stdout, r"::warning::.*not valid JSON")
        self.assertEqual(self.daemon_json.read_text(), "{ not json")
        self.assertEqual(self.restarts(), "")

    def curl_urls(self):
        return self.curl_log.read_text().split() if self.curl_log.exists() else []

    def test_uses_the_mirror_when_it_serves_moving_tags_fresh_or_not_at_all(self):
        for why, env in [
            ("the mirror has the current digest", {}),
            ("the mirror does not have the tag", {"STUB_MIRROR_STATUS": "404"}),
        ]:
            with self.subTest(why):
                self.daemon_json.unlink(missing_ok=True)
                r = self.run_script(
                    FRESH_IMAGES="camunda/camunda:SNAPSHOT camunda/camunda:8.10-SNAPSHOT", **env
                )
                self.assertEqual(r.returncode, 0, r.stderr)
                self.assertEqual(self.config(), {"registry-mirrors": [MIRROR]})

    def test_falls_back_to_docker_hub_when_the_mirror_may_serve_a_stale_moving_tag(self):
        for why, env, message in [
            ("the mirror serves another digest", {"STUB_MIRROR_DIGEST": STALE_DIGEST}, "serves a stale"),
            ("the mirror errors", {"STUB_MIRROR_STATUS": "503"}, "HTTP 503"),
            (
                "a later line of a multi-line list is stale",
                {"FRESH_IMAGES": "postgres:18\ncamunda/camunda", "STUB_MIRROR_STATUS": "404"},
                "not a Docker Hub image",
            ),
            ("the entry is not a name:tag", {"FRESH_IMAGES": "camunda/camunda"}, "not a Docker Hub image"),
            ("the entry names another registry", {"FRESH_IMAGES": "docker.io/camunda/camunda:SNAPSHOT"}, "not a Docker Hub image"),
        ]:
            with self.subTest(why):
                r = self.run_script(**{"FRESH_IMAGES": "postgres:18 camunda/camunda:SNAPSHOT", **env})
                self.assertEqual(r.returncode, 0, r.stderr)
                self.assertIn(message, r.stdout)
                self.assertIn("pulling from Docker Hub directly", r.stdout)
                self.assertFalse(self.daemon_json.exists(), "daemon.json should not be written")
                self.assertEqual(self.restarts(), "")

    def test_checks_library_images_under_the_library_namespace(self):
        r = self.run_script(FRESH_IMAGES="postgres:18")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn(f"{MIRROR}/v2/library/postgres/manifests/18", self.curl_urls())

    def test_uses_the_mirror_unchecked_when_docker_hub_cannot_be_reached(self):
        r = self.run_script(FRESH_IMAGES="camunda/camunda:SNAPSHOT", STUB_HUB_FAILS="1")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertIn("::warning::Cannot read camunda/camunda:SNAPSHOT from Docker Hub", r.stdout)
        self.assertEqual(self.config(), {"registry-mirrors": [MIRROR]})

    def test_does_not_query_registries_without_fresh_images(self):
        r = self.run_script()
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertEqual(self.curl_urls(), [])


if __name__ == "__main__":
    unittest.main()
