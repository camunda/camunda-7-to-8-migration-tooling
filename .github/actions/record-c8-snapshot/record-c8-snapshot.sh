#!/usr/bin/env bash
# Records the resolved Camunda 8 SNAPSHOT builds and the MyBatis / io.camunda dependency tree.
#
# Environment:
#   RECORD_DIR        output directory (default: a temporary directory)
#   MAVEN_ARGS_EXTRA  extra Maven arguments, word-split on purpose (profiles, -D version overrides)
#   MAVEN_REPO_LOCAL  local Maven repository (default: ~/.m2/repository)
#   GITHUB_STEP_SUMMARY  when set, the report is appended to it
#
# Diagnostics only: always exits 0. Every failure is reported as a `::warning::` annotation and is
# also visible in the report.
set -u

RECORD_DIR="${RECORD_DIR:-$(mktemp -d)}"
REPO="${MAVEN_REPO_LOCAL:-$HOME/.m2/repository}"
TREE="$RECORD_DIR/dependency-tree.txt"
SNAPSHOTS="$RECORD_DIR/resolved-snapshots.txt"
REPORT="$RECORD_DIR/c8-snapshot-record.md"
LOG="$RECORD_DIR/maven.log"
mkdir -p "$RECORD_DIR" || exit 0
: > "$TREE"
: > "$SNAPSHOTS"

problems=""
note_problem() {
  echo "::warning::$1"
  problems="${problems}- $1"$'\n'
}

# Bounded, so a hung resolution cannot eat into the job's timeout. The tree resolves the same
# modules the test step resolves next, so the work is not wasted.
# shellcheck disable=SC2086
timeout 300 mvn dependency:tree -Dincludes=org.mybatis,io.camunda \
  -DoutputFile="$TREE" -DappendOutput=true --batch-mode ${MAVEN_ARGS_EXTRA:-} > "$LOG" 2>&1
mvn_status=$?
if [ "$mvn_status" -ne 0 ]; then
  note_problem "mvn dependency:tree exited with status $mvn_status; the tree may be incomplete (see maven.log in the artifact)."
fi

# io.camunda SNAPSHOT coordinates from the tree. A dependency token is
# group:artifact:type[:classifier]:version:scope, so the version is the second to last field.
# Reactor modules have no remote metadata and are skipped by the lookup below.
{
  grep -oE 'io\.camunda:[^[:space:]]+' "$TREE" 2>/dev/null |
    awk -F: '$(NF-1) ~ /-SNAPSHOT$/ { print $1 ":" $2 ":" $(NF-1) }' | sort -u
} > "$RECORD_DIR/coordinates.txt"

{
  printf '%s\t%s\t%s\t%s\t%s\n' "artifact" "version" "timestamp" "build" "repository"
  while IFS=: read -r group artifact version; do
    [ -n "$artifact" ] || continue
    dir="$REPO/${group//.//}/$artifact/$version"
    for meta in "$dir"/maven-metadata-*.xml; do
      [ -f "$meta" ] || continue
      repo_id="${meta##*/maven-metadata-}"
      repo_id="${repo_id%.xml}"
      [ "$repo_id" != "local" ] || continue
      ts=$(sed -n 's:.*<timestamp>\(.*\)</timestamp>.*:\1:p' "$meta" | head -n 1)
      build=$(sed -n 's:.*<buildNumber>\(.*\)</buildNumber>.*:\1:p' "$meta" | head -n 1)
      printf '%s\t%s\t%s\t%s\t%s\n' "$group:$artifact" "$version" "${ts:-unknown}" "${build:-unknown}" "$repo_id"
    done
  done < "$RECORD_DIR/coordinates.txt"
} > "$SNAPSHOTS"

snapshot_rows=$(($(wc -l < "$SNAPSHOTS") - 1))
if [ "$snapshot_rows" -le 0 ]; then
  # Not a warning: a job that pins a released Camunda 8 version legitimately resolves no snapshot,
  # and the reactor's own modules are SNAPSHOTs without remote metadata.
  echo "::notice::No remote io.camunda SNAPSHOT metadata found under $REPO (expected for a released Camunda 8 version)."
fi
if ! grep -q 'org\.mybatis:' "$TREE" 2>/dev/null; then
  note_problem "No org.mybatis artifact in the dependency tree."
fi

{
  echo "### Resolved Camunda 8 snapshot and MyBatis"
  echo
  echo "Maven arguments: \`${MAVEN_ARGS_EXTRA:-(none)}\`"
  echo
  if [ -n "$problems" ]; then
    echo "Problems recording:"
    echo
    printf '%s' "$problems"
    echo
  fi
  echo "MyBatis versions:"
  echo
  echo '```'
  grep -oE 'org\.mybatis:[^[:space:]]+' "$TREE" 2>/dev/null | awk -F: '{ print $1 ":" $2 ":" $(NF-1) }' | sort -u
  echo '```'
  echo
  echo "Resolved io.camunda SNAPSHOT builds (${snapshot_rows} artifacts):"
  echo
  echo '```'
  column -t -s "$(printf '\t')" "$SNAPSHOTS" 2>/dev/null || cat "$SNAPSHOTS"
  echo '```'
  echo
  echo "<details><summary>Dependency tree (<code>-Dincludes=org.mybatis,io.camunda</code>)</summary>"
  echo
  echo '```'
  cat "$TREE"
  echo '```'
  echo
  echo "</details>"
} > "$REPORT"

echo "::group::Resolved Camunda 8 snapshot and MyBatis versions"
cat "$REPORT"
echo "::endgroup::"

if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
  cat "$REPORT" >> "$GITHUB_STEP_SUMMARY" || true
fi
exit 0
