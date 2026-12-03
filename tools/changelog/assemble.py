#!/usr/bin/env python3
"""Assemble changelog fragments into the English and Russian changelogs.

One pull request adds a pair of small files, not a line at the top of the
changelog:

    changelog.d/<name>.md
    docs/ru/changelog.d/<name>.md

``--version`` inserts those notes under a new ``## [version] - date`` heading
(after ``[Unreleased]``) and deletes the fragments. ``--check`` validates the
fragments without writing. A fragment satisfies the changelog note; editing
``CHANGELOG.md`` directly is no longer required.

Categories (English or Russian heading, either file):

    ### Added / Добавлено
    ### Changed / Изменено
    ### Deprecated / Устарело
    ### Removed / Удалено
    ### Fixed / Исправлено
    ### Security / Безопасность
"""

from __future__ import annotations

import argparse
import re
import sys
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
EN_DIR = ROOT / "changelog.d"
RU_DIR = ROOT / "docs" / "ru" / "changelog.d"
EN_CHANGELOG = ROOT / "CHANGELOG.md"
RU_CHANGELOG = ROOT / "docs" / "ru" / "changelog.md"
SKIP_NAMES = {"README.md"}

# key -> (english heading, russian heading)
CATEGORIES = (
    ("added", "Added", "Добавлено"),
    ("changed", "Changed", "Изменено"),
    ("deprecated", "Deprecated", "Устарело"),
    ("removed", "Removed", "Удалено"),
    ("fixed", "Fixed", "Исправлено"),
    ("security", "Security", "Безопасность"),
)
HEADING_TO_KEY = {}
for key, en_title, ru_title in CATEGORIES:
    HEADING_TO_KEY[en_title.lower()] = key
    HEADING_TO_KEY[ru_title.lower()] = key

HEADING = re.compile(r"^###\s+(.+?)\s*$", re.M)
FRAGMENT_NAME = re.compile(r"^[a-z0-9][a-z0-9.-]*\.md$")
VERSION_HEADING = re.compile(r"^## \[([^\]]+)\](?:\s+-\s+\S+)?\s*$", re.M)
UNRELEASED = re.compile(r"^## \[Unreleased\]\s*$", re.M)
COMPARE_REPO = "https://github.com/iot-solutions-ru/ispf/compare"


class FragmentError(Exception):
    pass


def fragment_files(directory: Path) -> list[Path]:
    if not directory.is_dir():
        return []
    files = []
    for path in sorted(directory.iterdir()):
        if not path.is_file() or path.name in SKIP_NAMES or path.name.startswith("."):
            continue
        if path.suffix != ".md":
            raise FragmentError(f"{path.relative_to(ROOT)}: fragment files must be .md")
        if not FRAGMENT_NAME.match(path.name):
            raise FragmentError(
                f"{path.relative_to(ROOT)}: use a lowercase file name such as changed-short-topic.md"
            )
        files.append(path)
    return files


def parse_fragment(text: str, path: Path) -> dict[str, str]:
    matches = list(HEADING.finditer(text))
    if not matches:
        raise FragmentError(
            f"{path}: expected a ### heading (Added, Changed, Deprecated, Removed, Fixed, Security "
            "or the Russian Добавлено, Изменено, Устарело, Удалено, Исправлено, Безопасность)"
        )
    sections: dict[str, list[str]] = {}
    for index, match in enumerate(matches):
        title = match.group(1).strip()
        key = HEADING_TO_KEY.get(title.lower())
        if key is None:
            raise FragmentError(f"{path}: unknown category {title!r}")
        end = matches[index + 1].start() if index + 1 < len(matches) else len(text)
        body = text[match.end() : end].strip()
        if not body:
            raise FragmentError(f"{path}: empty {title} section")
        if not any(line.startswith("- ") for line in body.splitlines()):
            raise FragmentError(f"{path}: {title} section needs at least one '- ' bullet")
        sections.setdefault(key, []).append(body)
    return {key: "\n\n".join(bodies) for key, bodies in sections.items()}


def paired_fragments() -> tuple[list[Path], list[Path]]:
    en_files = fragment_files(EN_DIR)
    ru_files = fragment_files(RU_DIR)
    en_names = {path.name for path in en_files}
    ru_names = {path.name for path in ru_files}
    missing_ru = sorted(en_names - ru_names)
    missing_en = sorted(ru_names - en_names)
    problems = []
    for name in missing_ru:
        problems.append(f"docs/ru/changelog.d/{name} is missing (pair of changelog.d/{name})")
    for name in missing_en:
        problems.append(f"changelog.d/{name} is missing (pair of docs/ru/changelog.d/{name})")
    if problems:
        raise FragmentError("\n".join(problems))
    return en_files, ru_files


def load_sections(files: list[Path]) -> dict[str, str]:
    merged: dict[str, list[str]] = {}
    for path in files:
        for key, body in parse_fragment(path.read_text(encoding="utf-8"), path.relative_to(ROOT)).items():
            merged.setdefault(key, []).append(body)
    return {key: "\n\n".join(bodies) for key, bodies in merged.items()}


def render_release(sections: dict[str, str], version: str, date: str, lang: str) -> str:
    titles = {key: en if lang == "en" else ru for key, en, ru in CATEGORIES}
    lines = [f"## [{version}] - {date}", ""]
    for key, _en, _ru in CATEGORIES:
        body = sections.get(key)
        if not body:
            continue
        lines.append(f"### {titles[key]}")
        lines.append("")
        lines.append(body.strip())
        lines.append("")
    return "\n".join(lines).rstrip() + "\n"


def _previous_version(text: str, insert_at: int) -> str | None:
    match = VERSION_HEADING.search(text, insert_at)
    if not match:
        return None
    version = match.group(1).strip()
    if version.lower() == "unreleased":
        return None
    return version


def insert_release(text: str, section: str, version: str) -> tuple[str, str | None]:
    if re.search(rf"^## \[{re.escape(version)}\]", text, re.M):
        raise FragmentError(f"changelog already has ## [{version}]")
    unreleased = UNRELEASED.search(text)
    if not unreleased:
        raise FragmentError("changelog is missing ## [Unreleased]")
    rest_start = unreleased.end()
    nxt = VERSION_HEADING.search(text, rest_start)
    if nxt:
        insert_at = nxt.start()
    else:
        link = re.search(r"^\[Unreleased\]:", text, re.M)
        insert_at = link.start() if link else len(text)
    previous = _previous_version(text, insert_at)
    updated = text[:insert_at].rstrip() + "\n\n" + section.strip() + "\n\n" + text[insert_at:].lstrip("\n")
    if not updated.endswith("\n"):
        updated += "\n"
    return updated, previous


def add_compare_link(text: str, version: str, previous: str | None) -> str:
    marker = f"[{version}]:"
    if marker in text or not previous:
        return text
    unreleased = re.search(r"^\[Unreleased\]:.*$", text, re.M)
    if not unreleased:
        return text
    line = f"[{version}]: {COMPARE_REPO}/v{previous}...v{version}"
    return text[: unreleased.end()] + "\n" + line + text[unreleased.end() :]


def changelog_note_satisfied(changed_paths: list[str]) -> str:
    """How a pull request records its changelog note.

    A fragment satisfies the note. A direct edit of the changelog files still
    counts while open branches move over. ``none`` is not an error: notes are
    required for user-visible changes, not for every pull request.
    """
    fragment = False
    legacy = False
    for path in changed_paths:
        if path.startswith("changelog.d/") or path.startswith("docs/ru/changelog.d/"):
            if path.endswith(".md") and not path.endswith("/README.md"):
                fragment = True
        if path in {"CHANGELOG.md", "docs/ru/changelog.md"}:
            legacy = True
    if fragment:
        return "fragment"
    if legacy:
        return "legacy"
    return "none"


def _validate() -> list[Path]:
    en_files, ru_files = paired_fragments()
    for path in en_files + ru_files:
        parse_fragment(path.read_text(encoding="utf-8"), path.relative_to(ROOT))
    return en_files


def assemble(version: str, date: str, *, dry_run: bool) -> bool:
    en_files, ru_files = paired_fragments()
    if not en_files:
        print("No changelog fragments.")
        return False
    en_section = render_release(load_sections(en_files), version, date, "en")
    ru_section = render_release(load_sections(ru_files), version, date, "ru")
    if dry_run:
        print(en_section)
        print("---")
        print(ru_section)
        return False
    en_text, previous = insert_release(EN_CHANGELOG.read_text(encoding="utf-8"), en_section, version)
    ru_text, _ru_previous = insert_release(RU_CHANGELOG.read_text(encoding="utf-8"), ru_section, version)
    en_text = add_compare_link(en_text, version, previous)
    EN_CHANGELOG.write_text(en_text, encoding="utf-8")
    RU_CHANGELOG.write_text(ru_text, encoding="utf-8")
    for path in en_files + ru_files:
        path.unlink()
    print(f"Assembled {len(en_files)} fragment(s) under ## [{version}] - {date}")
    return True


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--version", help="Release version without a leading v, for example 1.0.20")
    parser.add_argument("--date", help="Release date YYYY-MM-DD (default: today, UTC)")
    parser.add_argument("--dry-run", action="store_true", help="Print the sections and keep the fragments")
    parser.add_argument("--check", action="store_true", help="Validate fragment pairs and stop")
    parser.add_argument(
        "--pending",
        action="store_true",
        help="List fragments waiting to be assembled (exit 0)",
    )
    parser.add_argument(
        "--require-assembled",
        action="store_true",
        help="Exit 1 when fragments are still present (release tag gate)",
    )
    args = parser.parse_args(argv)

    try:
        if args.check:
            files = _validate()
            print(f"changelog fragments OK ({len(files)} paired)")
            return 0
        if args.pending or args.require_assembled:
            files = _validate()
            if not files:
                print("No changelog fragments waiting.")
                return 0
            names = ", ".join(path.name for path in files)
            command = "python tools/changelog/assemble.py --version <version>"
            print(f"Changelog fragments waiting: {names}")
            print(f"Assemble them under the release heading, then commit: {command}")
            if args.require_assembled:
                print(
                    "A release tag must point at the commit that already contains that heading. "
                    "This workflow does not edit the changelog on the tag.",
                    file=sys.stderr,
                )
                return 1
            return 0
        if not args.version:
            parser.error("--version is required unless --check, --pending, or --require-assembled is set")
        if not re.fullmatch(r"\d+\.\d+\.\d+(?:[-+][0-9A-Za-z.-]+)?", args.version):
            raise FragmentError(f"version must look like 1.2.3, got {args.version!r}")
        date = args.date or datetime.now(timezone.utc).date().isoformat()
        if not re.fullmatch(r"\d{4}-\d{2}-\d{2}", date):
            raise FragmentError(f"date must be YYYY-MM-DD, got {date!r}")
        assemble(args.version, date, dry_run=args.dry_run)
    except FragmentError as exc:
        print(str(exc), file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
