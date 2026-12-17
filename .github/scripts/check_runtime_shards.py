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

Usage: check_runtime_shards.py [repository-root]
"""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

NS = {"m": "http://maven.apache.org/POM/4.0.0"}
POM = "data-migrator/qa/integration-tests/pom.xml"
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
