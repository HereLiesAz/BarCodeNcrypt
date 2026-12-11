#!/usr/bin/env python3
"""Fail when a relative Markdown link in README.md, TODO.md, AGENTS_SETUP.md, CHANGELOG.md,
tasks/ or docs/ points at a file or a heading that does not exist.

External links (http, https, mailto) are not fetched. Run from anywhere: python3 scripts/check-doc-links.py
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TOP = ["README.md", "TODO.md", "AGENTS_SETUP.md", "AGENTS.md", "CHANGELOG.md"]
LINK = re.compile(r"(?<!!)\[[^\]]*\]\(([^)\s]+)(?:\s+\"[^\"]*\")?\)")
FENCE = re.compile(r"^\s*(```|~~~)")


def slug(heading: str) -> str:
    text = re.sub(r"[`*_]", "", heading.strip().lower())
    text = re.sub(r"[^\w\- ]", "", text)
    return text.replace(" ", "-")


def split(path: Path):
    """Yields (line_number, line) for lines outside code fences."""
    fenced = False
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        if FENCE.match(line):
            fenced = not fenced
            continue
        if not fenced:
            yield number, line


def anchors(path: Path) -> set:
    found = set()
    for _, line in split(path):
        match = re.match(r"^#{1,6}\s+(.*)$", line)
        if match:
            found.add(slug(match.group(1)))
    return found


def main() -> int:
    files = [ROOT / name for name in TOP if (ROOT / name).exists()]
    for folder in ("docs", "tasks"):
        files += sorted((ROOT / folder).rglob("*.md"))
    errors = []
    for path in files:
        for number, line in split(path):
            line = re.sub(r"`[^`]*`", "", line)
            for target in LINK.findall(line):
                if re.match(r"^(https?:|mailto:)", target):
                    continue
                name, _, fragment = target.partition("#")
                destination = path if name == "" else (path.parent / name).resolve()
                where = f"{path.relative_to(ROOT)}:{number}"
                if not destination.exists():
                    errors.append(f"{where}: missing target {target}")
                elif fragment and destination.suffix == ".md" and fragment not in anchors(destination):
                    errors.append(f"{where}: no heading #{fragment} in {destination.relative_to(ROOT)}")
    for error in errors:
        print(error)
    print(f"checked {len(files)} files, {len(errors)} broken link(s)")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
