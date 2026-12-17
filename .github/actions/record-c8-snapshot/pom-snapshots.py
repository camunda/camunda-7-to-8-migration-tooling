"""Lists io.camunda SNAPSHOT parent and imported BOM POMs that `dependency:tree` does not show.

Usage: pom-snapshots.py <project dir> <local Maven repository> <tree coordinates file> [-Dname=value ...]

`mvn dependency:tree` lists dependencies only. A parent POM or a BOM imported with
`<scope>import</scope>` (for example io.camunda:zeebe-parent) is resolved too, and it can change
the managed versions, so its snapshot build belongs in the record. The POMs of the project (all
pom.xml files below <project dir>) are read for io.camunda parents and imports with a SNAPSHOT
version. The resolved SNAPSHOT POMs in the local repository, and the POMs of the SNAPSHOT
dependencies listed in the coordinates file (group:artifact:type:classifier:version per line), are
followed the same way.

Prints one `group:artifact:pom::version` coordinate per line, the format of the tree inventory.
Anything that cannot be read or resolved is skipped: this is diagnostics, and the exit status is 0.
"""

import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

GROUP = "io.camunda"
MAX_DEPTH = 10
SKIPPED_DIRS = {"target", "node_modules", ".git"}


def local(tag):
    return tag.rsplit("}", 1)[-1]


def child_text(element, name):
    for child in element:
        if local(child.tag) == name:
            return (child.text or "").strip()
    return ""


def child(element, name):
    for item in element:
        if local(item.tag) == name:
            return item
    return None


def parse(path):
    try:
        return ET.parse(path).getroot()
    except (ET.ParseError, OSError):
        return None


def properties(root):
    props = {}
    section = child(root, "properties")
    if section is not None:
        for prop in section:
            props.setdefault(local(prop.tag), (prop.text or "").strip())
    return props


def resolve(value, props):
    for _ in range(10):
        replaced = re.sub(r"\$\{([^}]+)\}", lambda m: props.get(m.group(1), m.group(0)), value)
        if replaced == value:
            break
        value = replaced
    return value


def references(root, base, overrides):
    """Returns (artifact, version) of the io.camunda SNAPSHOT parent and imported BOMs of a POM."""
    parent = child(root, "parent")
    props = dict(base)
    props.update(properties(root))
    if parent is not None:
        props["project.parent.version"] = child_text(parent, "version")
    props["project.version"] = child_text(root, "version") or (
        child_text(parent, "version") if parent is not None else ""
    )
    props.update(overrides)
    found = []
    if parent is not None and child_text(parent, "groupId") == GROUP:
        found.append((child_text(parent, "artifactId"), resolve(child_text(parent, "version"), props)))
    management = child(root, "dependencyManagement")
    dependencies = child(management, "dependencies") if management is not None else None
    for dependency in dependencies if dependencies is not None else []:
        if (
            child_text(dependency, "groupId") == GROUP
            and child_text(dependency, "scope") == "import"
            and child_text(dependency, "type") == "pom"
        ):
            found.append((child_text(dependency, "artifactId"), resolve(child_text(dependency, "version"), props)))
    return [(a, v) for a, v in found if a and v.endswith("-SNAPSHOT") and "${" not in v]


def project_poms(project_dir):
    for path in sorted(project_dir.rglob("pom.xml")):
        if not SKIPPED_DIRS.intersection(path.relative_to(project_dir).parts):
            yield path


def main(argv):
    project_dir, repo = Path(argv[1]), Path(argv[2])
    seeds_file = Path(argv[3])
    overrides = {}
    for arg in argv[4:]:
        match = re.fullmatch(r"-D([^=]+)=(.*)", arg)
        if match:
            overrides[match.group(1)] = match.group(2)

    roots = [root for root in map(parse, project_poms(project_dir)) if root is not None]
    base = {}
    # Properties such as version.camunda-8 live in the aggregator above the directory Maven runs in.
    ancestors = []
    for directory in project_dir.resolve().parents:
        if not (directory / "pom.xml").is_file():
            break
        ancestors.append(parse(directory / "pom.xml"))
    for root in roots + [a for a in ancestors if a is not None]:
        for name, value in properties(root).items():
            base.setdefault(name, value)

    # Parents and imports of the project's own POMs.
    found = set()
    queue = []
    for root in roots:
        for reference in references(root, base, overrides):
            found.add(reference)
            queue.append((*reference, 1))
    # The POMs of the SNAPSHOT dependencies from the tree have parents and imports too, but their
    # own rows are already in the inventory: follow them without reporting them again.
    if seeds_file.is_file():
        for line in seeds_file.read_text().splitlines():
            parts = line.split(":")
            if len(parts) == 5 and parts[0] == GROUP:
                queue.append((parts[1], parts[4], 1))

    seen = set()
    while queue:
        artifact, version, depth = queue.pop()
        if (artifact, version) in seen or depth >= MAX_DEPTH:
            continue
        seen.add((artifact, version))
        pom = repo.joinpath(*GROUP.split("."), artifact, version, f"{artifact}-{version}.pom")
        root = parse(pom) if pom.is_file() else None
        if root is not None:
            for reference in references(root, base, overrides):
                found.add(reference)
                queue.append((*reference, depth + 1))

    for artifact, version in sorted(found):
        print(f"{GROUP}:{artifact}:pom::{version}")


if __name__ == "__main__":
    try:
        main(sys.argv)
    except Exception as error:  # diagnostics must never fail the job
        print(f"pom-snapshots.py: {error}", file=sys.stderr)
