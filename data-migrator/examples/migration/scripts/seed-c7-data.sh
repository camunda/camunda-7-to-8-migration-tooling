#!/usr/bin/env bash
set -euo pipefail

C7_REST_URL="${1:-http://localhost:8080/engine-rest}"
BPMN_FILE="$(dirname "$0")/../bpmn/c7/migration-demo.bpmn"

echo "Waiting for Camunda 7 at ${C7_REST_URL}..."
for attempt in $(seq 1 60); do
  if curl --silent --show-error --fail "${C7_REST_URL}/engine" >/dev/null; then
    break
  fi
  if [ "${attempt}" -eq 60 ]; then
    echo "Camunda 7 did not become ready." >&2
    exit 1
  fi
  sleep 2
done

curl --silent --show-error --fail \
  -F "deployment-name=migration-demo" \
  -F "enable-duplicate-filtering=true" \
  -F "migration-demo.bpmn=@${BPMN_FILE}" \
  "${C7_REST_URL}/deployment/create" >/dev/null

RUNTIME_INSTANCE_ID="$(
  curl --silent --show-error --fail \
    -H "Content-Type: application/json" \
    -d '{"businessKey":"runtime-example","variables":{"exampleValue":{"value":"runtime"}}}' \
    "${C7_REST_URL}/process-definition/key/migrationDemo/start" |
    jq --raw-output '.id'
)"

HISTORY_INSTANCE_ID="$(
  curl --silent --show-error --fail \
    -H "Content-Type: application/json" \
    -d '{"businessKey":"history-example","variables":{"exampleValue":{"value":"history"}}}' \
    "${C7_REST_URL}/process-definition/key/migrationDemo/start" |
    jq --raw-output '.id'
)"

TASK_ID="$(
  curl --silent --show-error --fail --get \
    --data-urlencode "processInstanceId=${HISTORY_INSTANCE_ID}" \
    "${C7_REST_URL}/task" |
    jq --raw-output '.[0].id'
)"

if [ -z "${RUNTIME_INSTANCE_ID}" ] || [ "${RUNTIME_INSTANCE_ID}" = "null" ] ||
  [ -z "${HISTORY_INSTANCE_ID}" ] || [ "${HISTORY_INSTANCE_ID}" = "null" ] ||
  [ -z "${TASK_ID}" ] || [ "${TASK_ID}" = "null" ]; then
  echo "Camunda 7 did not return the expected instance or task IDs." >&2
  exit 1
fi

curl --silent --show-error --fail \
  -H "Content-Type: application/json" \
  -d '{}' \
  "${C7_REST_URL}/task/${TASK_ID}/complete" >/dev/null

echo "Created active runtime instance ${RUNTIME_INSTANCE_ID}."
echo "Created completed history instance ${HISTORY_INSTANCE_ID}."
