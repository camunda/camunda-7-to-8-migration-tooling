#!/usr/bin/env bash
# Point the Docker daemon at a Docker Hub registry mirror, so Testcontainers and
# other image pulls do not depend on Docker Hub alone (rate limits, outages,
# camunda/camunda-7-to-8-migration-tooling#4437). The daemon falls back to
# Docker Hub for anything the mirror cannot serve, so a miss is never worse
# than not using the mirror. Ported from camunda/sdk-infra#169.
#
# Every problem that stops the mirror being configured is a warning, not a
# failure: images can still be pulled from Docker Hub directly. The one
# exception is a daemon that is not running even with its original
# configuration restored, since nothing can start without Docker.
#
# Env:
#   REGISTRY_MIRROR     mirror URL; empty disables this step
#   DOCKER_DAEMON_JSON  daemon config path (default /etc/docker/daemon.json)
set -euo pipefail

mirror="${REGISTRY_MIRROR:-}"
daemon_json="${DOCKER_DAEMON_JSON:-/etc/docker/daemon.json}"

skip() {
  echo "::warning::$1; pulling from Docker Hub directly"
  exit 0
}

if [ -z "$mirror" ]; then
  echo "registry-mirror is empty; pulling from Docker Hub directly"
  exit 0
fi
if [ "${RUNNER_OS:-}" != "Linux" ]; then
  echo "Not a Linux runner (${RUNNER_OS:-unknown}); leaving the Docker daemon config alone"
  exit 0
fi
# Scheme, host, optional port and path: nothing the daemon could reject.
if ! [[ "$mirror" =~ ^https?://[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?(:[0-9]{1,5})?(/[A-Za-z0-9._~/-]*)?$ ]]; then
  skip "registry-mirror '$mirror' is not a valid http(s) URL"
fi
command -v jq > /dev/null || skip "jq is not installed"
# -n: with no passwordless sudo, fail instead of waiting for a password.
sudo -n true 2> /dev/null || skip "passwordless sudo is not available"

# Restarting the daemon stops every running container, such as a job's
# service containers. Rather than take those down, do without the mirror.
running="$(docker ps -q)" || skip "Cannot list running containers"
[ -z "$running" ] || skip "Containers are already running, so Docker is not restarted to add the registry mirror"
# The daemon is restarted through systemd, so it has to be managing it.
sudo -n systemctl is-active --quiet docker || skip "Docker is not an active systemd service"

existed=false
current='{}'
if sudo -n test -e "$daemon_json"; then
  existed=true
  current="$(sudo -n cat "$daemon_json")" || skip "Cannot read $daemon_json"
  [ -n "$current" ] || current='{}'
fi

# Put the mirror first and keep any mirrors and settings already configured.
updated="$(jq --arg m "$mirror" \
  '.["registry-mirrors"] = ([$m] + ((.["registry-mirrors"] // []) - [$m]))' \
  <<< "$current")" || skip "$daemon_json is not valid JSON"

if [ "$(jq -S . <<< "$current")" = "$(jq -S . <<< "$updated")" ]; then
  echo "Registry mirror $mirror is already configured"
  docker info --format 'Registry mirrors: {{.RegistryConfig.Mirrors}}'
  exit 0
fi

tmp=''
cleanup() { [ -z "$tmp" ] || sudo -n rm -f "$tmp" || true; }
trap cleanup EXIT

# Replace $daemon_json with $1 atomically. The temporary file is created
# private and, for an existing config, takes on its mode and owner, so a 0600
# config (it can hold proxy credentials) never becomes world-readable.
replace_config() {
  sudo -n mkdir -p "$(dirname "$daemon_json")" &&
    tmp="$(sudo -n mktemp "$daemon_json.XXXXXX")" || return 1
  if [ "$existed" = true ]; then
    sudo -n cp -p "$daemon_json" "$tmp" || return 1
  else
    sudo -n chmod 644 "$tmp" || return 1
  fi
  sudo -n tee "$tmp" <<< "$1" > /dev/null &&
    sudo -n mv "$tmp" "$daemon_json" &&
    tmp=''
}

# Catch anything else the daemon would refuse before it is restarted with it.
if command -v dockerd > /dev/null; then
  candidate="$(mktemp)"
  printf '%s\n' "$updated" > "$candidate"
  if ! sudo -n dockerd --validate --config-file "$candidate" > /dev/null 2>&1; then
    rm -f "$candidate"
    skip "dockerd rejects the configuration with registry mirror $mirror"
  fi
  rm -f "$candidate"
fi

replace_config "$updated" || skip "Cannot write $daemon_json"

if ! sudo -n systemctl restart docker; then
  echo "::warning::Docker did not restart with registry mirror $mirror; restoring the previous configuration"
  if [ "$existed" = true ]; then
    replace_config "$current" || echo "::warning::Cannot restore $daemon_json"
  else
    sudo -n rm -f "$daemon_json" || echo "::warning::Cannot remove $daemon_json"
  fi
  if ! sudo -n systemctl restart docker && ! docker info > /dev/null 2>&1; then
    echo "::error::Docker is not running after restoring its previous configuration"
    exit 1
  fi
  exit 0
fi

docker info --format 'Registry mirrors: {{.RegistryConfig.Mirrors}}'
