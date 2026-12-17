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

# io.camunda SNAPSHOT coordinates from the tree, as group:artifact:type:classifier:version
# (classifier may be empty). A dependency token is group:artifact:type[:classifier]:version:scope.
# Reactor modules have no remote metadata and are skipped by the lookup below.
{
  grep -oE 'io\.camunda:[^[:space:]]+' "$TREE" 2>/dev/null |
    awk -F: '
      # Maven also resolves the POM of every dependency, and a snapshot POM can be at another build
      # than its jar, so each jar dependency gets a POM coordinate too.
      NF == 5 && $4 ~ /-SNAPSHOT$/ { print $1 ":" $2 ":" $3 "::" $4; print $1 ":" $2 ":pom::" $4 }
      NF == 6 && $5 ~ /-SNAPSHOT$/ { print $1 ":" $2 ":" $3 ":" $4 ":" $5; print $1 ":" $2 ":pom::" $5 }' | sort -u
} > "$RECORD_DIR/coordinates.txt"

# Parent POMs and imported BOMs (io.camunda:zeebe-parent) are resolved but are not dependencies, so the
# tree does not list them. They can change managed versions, so they belong in the record.
# shellcheck disable=SC2086
if pom_coordinates=$(python3 -I "$(dirname "${BASH_SOURCE[0]}")/pom-snapshots.py" "$PWD" "$REPO" \
  "$RECORD_DIR/coordinates.txt" ${MAVEN_ARGS_EXTRA:-} 2>> "$LOG"); then
  printf '%s\n' "$pom_coordinates" | grep . >> "$RECORD_DIR/coordinates.txt"
  sort -u -o "$RECORD_DIR/coordinates.txt" "$RECORD_DIR/coordinates.txt"
else
  note_problem "Could not list parent and imported BOM POM snapshots; they are missing from the record (see maven.log in the artifact)."
fi

# Prints the resolved snapshot value (for example 8.11.0-20261217.042409-1000) of the file with the
# given extension and classifier from a maven-metadata file. Each file of a snapshot has its own
# <snapshotVersion>, and they can be at different builds, so the top-level <snapshot> (the latest
# deploy of any file) is used only by legacy metadata that has no <snapshotVersions>.
# Prints nothing when the metadata has no entry for that file.
snapshot_value() {
  sed 's/>[[:space:]]*</>\n</g' "$1" | awk -v want_ext="$2" -v want_cls="$3" '
    function text(line) { gsub(/<[^>]*>|[[:space:]]/, "", line); return line }
    /<snapshotVersion>/ { in_sv = 1; has_sv = 1; ext = ""; cls = ""; val = ""; next }
    /<\/snapshotVersion>/ {
      in_sv = 0
      if (ext == want_ext && cls == want_cls && val != "" && found == "") found = val
      next
    }
    in_sv && /<extension>/ { ext = text($0); next }
    in_sv && /<classifier>/ { cls = text($0); next }
    in_sv && /<value>/ { val = text($0); next }
    !in_sv && /<timestamp>/ { ts = text($0) }
    !in_sv && /<buildNumber>/ { bn = text($0) }
    END {
      if (found != "") print found
      else if (!has_sv && ts != "") print "legacy-" ts "-" bn
    }'
}

{
  printf '%s\t%s\t%s\t%s\t%s\n' "artifact" "version" "timestamp" "build" "repository"
  while IFS=: read -r group artifact type classifier version; do
    [ -n "$artifact" ] || continue
    # Maven maps the test-jar type to the jar extension with the tests classifier.
    extension="$type"
    if [ "$type" = "test-jar" ]; then
      extension="jar"
      classifier="tests"
    fi
    label="$group:$artifact${classifier:+:$classifier}"
    [ "$extension" = "jar" ] || label="$label ($extension)"
    dir="$REPO/${group//.//}/$artifact/$version"
    for meta in "$dir"/maven-metadata-*.xml; do
      [ -f "$meta" ] || continue
      repo_id="${meta##*/maven-metadata-}"
      repo_id="${repo_id%.xml}"
      [ "$repo_id" != "local" ] || continue
      value=$(snapshot_value "$meta" "$extension" "$classifier")
      ts="unknown"
      build="unknown"
      # value is <base version>-<timestamp>-<build number>
      if [[ "$value" =~ -([0-9]{8}\.[0-9]{6})-([0-9]+)$ ]]; then
        ts="${BASH_REMATCH[1]}"
        build="${BASH_REMATCH[2]}"
      elif [ -n "$value" ]; then
        ts="$value"
      fi
      printf '%s\t%s\t%s\t%s\t%s\n' "$label" "$version" "$ts" "$build" "$repo_id"
    done
  done < "$RECORD_DIR/coordinates.txt"
} > "$SNAPSHOTS"

# A jar dependency's own POM row only adds information when it is at another build than the jar
# (same version, timestamp, build and repository). Parent and BOM POM rows have no jar row.
awk -F'\t' '
  function base(label) { sub(/ \(pom\)$/, "", label); split(label, parts, ":"); return parts[1] ":" parts[2] }
  { line[NR] = $0; label[NR] = $1; key[NR] = $2 FS $3 FS $4 FS $5 }
  END {
    for (i = 2; i <= NR; i++) if (label[i] !~ / \(/) jar[base(label[i]) FS key[i]] = 1
    for (i = 1; i <= NR; i++)
      if (!(label[i] ~ / \(pom\)$/ && (base(label[i]) FS key[i]) in jar)) print line[i]
  }' "$SNAPSHOTS" > "$SNAPSHOTS.tmp" && mv "$SNAPSHOTS.tmp" "$SNAPSHOTS"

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
