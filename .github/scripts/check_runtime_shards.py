#!/usr/bin/env python3
"""Checks that every runtime integration test class runs in exactly one CI shard.

The runtime shards are Maven profiles (`runtime-<shard>`) in
data-migrator/qa/integration-tests/pom.xml that select test classes with Surefire include and
exclude patterns. `runtime-only` selects the whole runtime suite. A class that no shard selects
would silently stop running in CI, and a class that two shards select would run twice.

The script reads the profiles, applies the patterns to every test class under src/test/java the
way Surefire does (an exclude wins over an include) and fails when a class of the runtime suite
is selected by no shard or by more than one. Runtime-only is the canonical inventory, so a class that a
shard selects must also be selected by runtime-only. ArchitectureTest runs in every shard on purpose.

A profile that ci.yml never schedules would never run either, so the script also checks that the
shard lists of the it-runtime-h2 and it-runtime-db jobs and the suite list of the nightly
it-database-camunda-matrix job name exactly the runtime-<shard> profiles of the pom.

Usage: check_runtime_shards.py [repository-root]
"""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

NS = {"m": "http://maven.apache.org/POM/4.0.0"}
POM = "data-migrator/qa/integration-tests/pom.xml"
CI = ".github/workflows/ci.yml"
TEST_ROOT = "data-migrator/qa/integration-tests/src/test/java"
ALL_SHARDS_CLASS = "ArchitectureTest"


def glob_to_regex(pattern):
    """Translates a Surefire (Ant style) pattern to a regex over the class file path."""
    if pattern.endswith(".java"):
        pattern = pattern[: -len(".java")] + ".class"
    out = []
    i = 0
    while i < len(pattern):
        if pattern.startswith("**/", i):
            out.append("(?:.*/)?")
            i += 3
        elif pattern.startswith("**", i):
            out.append(".*")
            i += 2
        elif pattern[i] == "*":
            out.append("[^/]*")
            i += 1
        elif pattern[i] == "?":
            out.append("[^/]")
            i += 1
        else:
            out.append(re.escape(pattern[i]))
            i += 1
    return re.compile("".join(out) + "$")


def profile_patterns(pom_path):
    """Returns {profile id: (includes, excludes)} for the surefire configuration of each profile."""
    root = ET.parse(pom_path).getroot()
    result = {}
    for profile in root.findall("m:profiles/m:profile", NS):
        pid = profile.findtext("m:id", namespaces=NS)
        for plugin in profile.findall("m:build/m:plugins/m:plugin", NS):
            if plugin.findtext("m:artifactId", namespaces=NS) != "maven-surefire-plugin":
                continue
            conf = plugin.find("m:configuration", NS)
            if conf is None:
                continue
            inc = [e.text.strip() for e in conf.findall("m:includes/m:include", NS)]
            exc = [e.text.strip() for e in conf.findall("m:excludes/m:exclude", NS)]
            result[pid] = (inc, exc)
    return result


def job_block(ci_text, job):
    """Text of one top-level job of ci.yml (up to the next top-level job)."""
    match = re.search(rf"^  {re.escape(job)}:\n(.*?)(?=^  [A-Za-z0-9_-]+:\n|\Z)", ci_text, re.S | re.M)
    return match.group(1) if match else None


def scheduled_shards(ci_text):
    """{job: set of shard names} that the CI matrices run, as profile suffixes (core, element, ...)."""
    result = {}
    block = job_block(ci_text, "it-runtime-h2")
    if block is not None:
        match = re.search(r"^\s+shard:\s*\n((?:\s+- [^\n]*\n)+)", block, re.M)
        if match:
            result["it-runtime-h2"] = {
                line.strip()[2:].split("#")[0].strip() for line in match.group(1).splitlines() if line.strip()
            }
    block = job_block(ci_text, "it-runtime-db")
    if block is not None:
        match = re.search(r"^\s+suite:\s*\[([^\]]*)\]", block, re.M)
        if match:
            result["it-runtime-db"] = {name.strip() for name in match.group(1).split(",") if name.strip()}
    block = job_block(ci_text, "it-database-camunda-matrix")
    if block is not None:
        match = re.search(r"^\s+suite:\s*\[([^\]]*)\]", block, re.M)
        if match:
            result["it-database-camunda-matrix"] = {
                name.strip()[len("runtime-"):]
                for name in match.group(1).split(",")
                if name.strip().startswith("runtime-")
            }
    return result


def check_matrices(root, shard_names):
    errors = []
    ci_path = Path(root) / CI
    if not ci_path.exists():
        return [f"{CI} not found"]
    scheduled = scheduled_shards(ci_path.read_text())
    for job in ("it-runtime-h2", "it-runtime-db", "it-database-camunda-matrix"):
        if job not in scheduled:
            errors.append(f"could not read the runtime shard list of job {job} in {CI}")
            continue
        for name in sorted(shard_names - scheduled[job]):
            errors.append(f"profile runtime-{name} is not scheduled in job {job} of {CI}, so its tests would never run")
        for name in sorted(scheduled[job] - shard_names):
            errors.append(f"job {job} of {CI} runs shard {name} but the pom has no profile runtime-{name}")
    return errors


def selects(patterns, class_path):
    includes, excludes = patterns
    if not any(glob_to_regex(p).match(class_path) for p in includes):
        return False
    return not any(glob_to_regex(p).match(class_path) for p in excludes)


def test_classes(test_root):
    """Class file paths (as Surefire sees them) of all top-level *Test classes."""
    return sorted(
        str(path.relative_to(test_root)).replace(".java", ".class")
        for path in Path(test_root).rglob("*Test.java")
    )


def check(root):
    root = Path(root)
    profiles = profile_patterns(root / POM)
    shards = {name: pats for name, pats in profiles.items() if name.startswith("runtime-") and name != "runtime-only"}
    errors = []
    if not shards:
        return ["no runtime-<shard> profile found in " + POM]
    errors.extend(check_matrices(root, {name[len("runtime-"):] for name in shards}))
    if "runtime-only" not in profiles:
        return ["profile runtime-only not found in " + POM]
    for name, pats in sorted(shards.items()):
        if not pats[0]:
            errors.append(f"{name} has no includes")
    for class_path in test_classes(root / TEST_ROOT):
        simple = class_path.rsplit("/", 1)[-1][: -len(".class")]
        selected = sorted(name for name, pats in shards.items() if selects(pats, class_path))
        if simple == ALL_SHARDS_CLASS:
            if len(selected) != len(shards):
                errors.append(f"{class_path} must run in every shard but runs in {selected}")
            continue
        in_suite = selects(profiles["runtime-only"], class_path)
        if len(selected) > 1:
            errors.append(f"{class_path} runs in several shards: {selected}")
        elif in_suite and not selected:
            errors.append(f"{class_path} is part of runtime-only but no shard runs it")
        elif selected and not in_suite:
            errors.append(
                f"{class_path} runs in {selected[0]} but is missing from runtime-only, "
                "so the check could not notice if the shard stopped running it"
            )
    return errors


def main(argv):
    root = argv[1] if len(argv) > 1 else Path(__file__).resolve().parents[2]
    errors = check(root)
    if errors:
        print("Runtime shard assignment is inconsistent:")
        for error in errors:
            print("  - " + error)
        print("Fix the surefire includes and excludes of the runtime-<shard> profiles in " + POM)
        return 1
    print("Every runtime test class runs in exactly one shard.")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
