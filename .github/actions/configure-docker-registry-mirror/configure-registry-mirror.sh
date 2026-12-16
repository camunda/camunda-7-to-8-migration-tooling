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
# A mirror can serve a stale copy of a moving tag such as camunda/camunda:SNAPSHOT,
# and the daemon only falls back to Docker Hub when the mirror misses, not when it
# is stale. For each image in FRESH_IMAGES the mirror is therefore used only if it
# serves the same manifest digest as Docker Hub (or does not have the tag at all,
# so the daemon pulls it from Docker Hub). Otherwise the mirror is skipped. A tag
# pushed between this check and the job's pull can still be served stale.
#
# Env:
#   REGISTRY_MIRROR     mirror URL; empty disables this step
#   FRESH_IMAGES        whitespace-separated Docker Hub images (name:tag) that the
#                       mirror must serve fresh, e.g. camunda/camunda:SNAPSHOT
#   DOCKER_DAEMON_JSON  daemon config path (default /etc/docker/daemon.json)
set -euo pipefail

mirror="${REGISTRY_MIRROR:-}"
fresh_images="${FRESH_IMAGES:-}"
daemon_json="${DOCKER_DAEMON_JSON:-/etc/docker/daemon.json}"
manifest_types='application/vnd.oci.image.index.v1+json, application/vnd.docker.distribution.manifest.list.v2+json, application/vnd.oci.image.manifest.v1+json, application/vnd.docker.distribution.manifest.v2+json'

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

# Print "<HTTP status> <Docker-Content-Digest>" for a manifest HEAD request to $1,
# with bearer token $2 if given. The digest is '-' when the response has none.
manifest_head() {
  local args=(-sSI --connect-timeout 5 --max-time 20 -H "Accept: $manifest_types")
  [ -z "${2:-}" ] || args+=(-H "Authorization: Bearer $2")
  local headers status digest
  headers="$(curl "${args[@]}" "$1" 2> /dev/null)" || return 1
  headers="${headers//$'\r'/}"
  status="$(awk 'toupper($1) ~ /^HTTP\// { s = $2 } END { print s }' <<< "$headers")"
  digest="$(awk 'tolower($1) == "docker-content-digest:" { d = $2 } END { print d }' <<< "$headers")"
  echo "${status:-000} ${digest:--}"
}

# -d '': read every line, so newline-separated entries are not dropped.
read -r -d '' -a fresh <<< "$fresh_images" || true
if [ "${#fresh[@]}" -gt 0 ]; then
  command -v curl > /dev/null || skip "curl is not installed, so the registry mirror cannot be checked for stale images"
fi
for image in "${fresh[@]}"; do
  if ! [[ "$image" =~ ^[a-z0-9]+([._-]+[a-z0-9]+)*(/[a-z0-9]+([._-]+[a-z0-9]+)*)?:[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}$ ]]; then
    skip "fresh-images entry '$image' is not a Docker Hub image name:tag"
  fi
  name="${image%:*}"
  tag="${image##*:}"
  [[ "$name" == */* ]] || name="library/$name"

  hub=''
  if token="$(curl -fsS --connect-timeout 5 --max-time 20 \
    "https://auth.docker.io/token?service=registry.docker.io&scope=repository:$name:pull" 2> /dev/null |
    jq -er .token)"; then
    hub="$(manifest_head "https://registry-1.docker.io/v2/$name/manifests/$tag" "$token")" || hub=''
  fi
  read -r hub_status hub_digest <<< "${hub:-000 -}"
  if [ "$hub_status" != 200 ] || [ "$hub_digest" = "-" ]; then
    # Falling back to Docker Hub would not help while it cannot be reached.
    echo "::warning::Cannot read $image from Docker Hub (HTTP $hub_status), so registry mirror $mirror is used without checking it for a stale copy"
    continue
  fi

  mirrored="$(manifest_head "${mirror%/}/v2/$name/manifests/$tag")" || mirrored='000 -'
  read -r mirror_status mirror_digest <<< "$mirrored"
  if [ "$mirror_status" = 404 ]; then
    echo "$image is not in registry mirror $mirror; Docker pulls it from Docker Hub"
  elif [ "$mirror_status" = 200 ] && [ "$mirror_digest" = "$hub_digest" ]; then
    echo "Registry mirror $mirror serves the current $image ($hub_digest)"
  elif [ "$mirror_status" = 200 ] && [ "$mirror_digest" != "-" ]; then
    skip "Registry mirror $mirror serves a stale $image ($mirror_digest; Docker Hub has $hub_digest)"
  else
    skip "Cannot check registry mirror $mirror for a stale $image (HTTP $mirror_status)"
  fi
done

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
