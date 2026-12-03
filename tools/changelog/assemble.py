#!/usr/bin/env python3
"""Assemble changelog fragments into the English and Russian changelogs.

One pull request adds a pair of small files, not a line at the top of the
changelog:

    changelog.d/<name>.md
    docs/ru/changelog.d/<name>.md

``--version`` moves those notes, and whatever is already under ``[Unreleased]``,
into a new ``## [version] - date`` heading and leaves ``[Unreleased]`` empty.
It then deletes the fragments. ``--check`` validates the fragments without
writing. A fragment satisfies the changelog note; editing ``CHANGELOG.md``
directly is no longer required.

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


def _unreleased_bounds(text: str) -> tuple[int, int, str | None]:
    """Return (end of the Unreleased heading, start of what follows it, previous version)."""
    unreleased = UNRELEASED.search(text)
    if not unreleased:
        raise FragmentError("changelog is missing ## [Unreleased]")
    nxt = VERSION_HEADING.search(text, unreleased.end())
    if nxt and nxt.group(1).strip().lower() != "unreleased":
        return unreleased.end(), nxt.start(), nxt.group(1).strip()
    link = re.search(r"^\[Unreleased\]:", text, re.M)
    body_end = link.start() if link else len(text)
    return unreleased.end(), body_end, None


def unreleased_body(text: str) -> str:
    heading_end, body_end, _previous = _unreleased_bounds(text)
    return text[heading_end:body_end].strip()


def _body_after_release_heading(section: str) -> str:
    lines = section.strip().splitlines()
    if lines and lines[0].startswith("## ["):
        rest = lines[1:]
        if rest and rest[0] == "":
            rest = rest[1:]
        return "\n".join(rest).strip()
    return section.strip()


def _parse_note_body(body: str) -> tuple[str, dict[str, str], list[tuple[str, str]]]:
    """Split a note body into leading prose, known categories, and other headings."""
    if not body.strip():
        return "", {}, []
    matches = list(HEADING.finditer(body))
    if not matches:
        return body.strip(), {}, []
    lead = body[: matches[0].start()].strip()
    known: dict[str, list[str]] = {}
    unknown: list[tuple[str, str]] = []
    for index, match in enumerate(matches):
        title = match.group(1).strip()
        end = matches[index + 1].start() if index + 1 < len(matches) else len(body)
        chunk = body[match.end() : end].strip()
        key = HEADING_TO_KEY.get(title.lower())
        if key is None:
            unknown.append((title, chunk))
            continue
        if chunk:
            known.setdefault(key, []).append(chunk)
    return lead, {key: "\n\n".join(parts) for key, parts in known.items()}, unknown


def compose_version_section(
    fragment_section: str,
    unreleased: str,
    version: str,
    date: str,
    lang: str,
) -> str:
    """One release heading: fragment notes, then the notes that were under Unreleased."""
    frag_lead, frag_known, frag_unknown = _parse_note_body(_body_after_release_heading(fragment_section))
    old_lead, old_known, old_unknown = _parse_note_body(unreleased)
    merged: dict[str, str] = {}
    for key, _en, _ru in CATEGORIES:
        parts = [part for part in (frag_known.get(key), old_known.get(key)) if part]
        if parts:
            merged[key] = "\n\n".join(parts)
    rendered = render_release(merged, version, date, lang).rstrip()
    extras: list[str] = []
    for lead in (frag_lead, old_lead):
        if lead:
            extras.append(lead)
    for title, chunk in frag_unknown + old_unknown:
        block = f"### {title}"
        if chunk:
            block += "\n\n" + chunk
        extras.append(block)
    if extras:
        rendered += "\n\n" + "\n\n".join(extras)
    return rendered.rstrip() + "\n"


def insert_release(
    text: str,
    fragment_section: str,
    version: str,
    date: str,
    lang: str,
) -> tuple[str, str | None]:
    """Replace the body of ``[Unreleased]`` with nothing and put it in ``[version]``.

    Fragment notes and the previous Unreleased notes share one version section.
    ``[Unreleased]`` is left as an empty heading.
    """
    if re.search(rf"^## \[{re.escape(version)}\]", text, re.M):
        raise FragmentError(f"changelog already has ## [{version}]")
    heading_end, body_end, previous = _unreleased_bounds(text)
    section = compose_version_section(fragment_section, text[heading_end:body_end], version, date, lang)
    updated = text[:heading_end].rstrip() + "\n\n" + section.strip() + "\n\n" + text[body_end:].lstrip("\n")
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


def version_headings(text: str) -> list[str]:
    """Release headings in file order, excluding ``[Unreleased]``."""
    found: list[str] = []
    for match in VERSION_HEADING.finditer(text):
        name = match.group(1).strip()
        if name.lower() == "unreleased" or name in found:
            continue
        found.append(name)
    return found


def one_sided_version_warning(en_text: str, ru_text: str) -> str | None:
    """Warn when a ``## [version]`` heading is in only one of the two changelogs."""
    en = version_headings(en_text)
    ru = version_headings(ru_text)
    en_set, ru_set = set(en), set(ru)
    only_en = [name for name in en if name not in ru_set]
    only_ru = [name for name in ru if name not in en_set]
    if not only_en and not only_ru:
        return None
    parts: list[str] = []
    if only_en:
        listed = ", ".join(f"## [{name}]" for name in only_en)
        parts.append(f"CHANGELOG.md has {listed}, which docs/ru/changelog.md does not")
    if only_ru:
        listed = ", ".join(f"## [{name}]" for name in only_ru)
        parts.append(f"docs/ru/changelog.md has {listed}, which CHANGELOG.md does not")
    return (
        "warning: version heading in only one changelog: "
        + "; ".join(parts)
        + ". This does not fail the release (a legacy edit may touch one file). "
        "Fragments are paired and, when any remain, must be assembled into both files."
    )


def _validate() -> list[Path]:
    en_files, ru_files = paired_fragments()
    for path in en_files + ru_files:
        parse_fragment(path.read_text(encoding="utf-8"), path.relative_to(ROOT))
    return en_files


def _has_notes(fragment_section: str, pending: str, version: str, date: str, lang: str) -> bool:
    """True when assemble would write more than a ``## [version]`` heading.

    An empty ``### Added`` stub is not a note: parsing drops it, and writing
    the heading alone would block a later assemble of that version.
    """
    if not pending.strip() and not _body_after_release_heading(fragment_section).strip():
        return False
    composed = compose_version_section(fragment_section, pending, version, date, lang)
    return bool(_body_after_release_heading(composed).strip())


def assemble(version: str, date: str, *, dry_run: bool) -> bool:
    en_files, ru_files = paired_fragments()
    en_pending = unreleased_body(EN_CHANGELOG.read_text(encoding="utf-8"))
    ru_pending = unreleased_body(RU_CHANGELOG.read_text(encoding="utf-8"))
    en_section = render_release(load_sections(en_files), version, date, "en") if en_files else ""
    ru_section = render_release(load_sections(ru_files), version, date, "ru") if ru_files else ""
    sides = (
        (EN_CHANGELOG, en_section, en_pending, "en", True),
        (RU_CHANGELOG, ru_section, ru_pending, "ru", False),
    )
    def notable(section: str, pending: str, lang: str) -> bool:
        return _has_notes(section, pending, version, date, lang)

    if not any(notable(section, pending, lang) for _path, section, pending, lang, _link in sides):
        print("No changelog fragments and [Unreleased] is empty.")
        return False
    if dry_run:
        blocks = [
            compose_version_section(section, pending, version, date, lang).rstrip("\n")
            for _path, section, pending, lang, _link in sides
            if notable(section, pending, lang)
        ]
        if blocks:
            print("\n---\n".join(blocks))
        return False
    # Build every side before writing any file. A failure on the second
    # language must not leave the first changelog already rewritten.
    planned: list[tuple[Path, str]] = []
    skipped: list[str] = []
    for path, section, pending, lang, link in sides:
        label = "CHANGELOG.md" if lang == "en" else "docs/ru/changelog.md"
        if not notable(section, pending, lang):
            skipped.append(label)
            continue
        updated, previous = insert_release(path.read_text(encoding="utf-8"), section, version, date, lang)
        if link:
            updated = add_compare_link(updated, version, previous)
        planned.append((path, updated))
    for path, updated in planned:
        path.write_text(updated, encoding="utf-8")
    wrote = bool(planned)
    if wrote and skipped:
        print(
            "warning: left unchanged (no fragments and no [Unreleased] notes): "
            + ", ".join(skipped)
            + ". The version heading is in the other changelog only until this file has notes.",
            file=sys.stderr,
        )
    for path in en_files + ru_files:
        path.unlink()
    if wrote:
        print(
            f"Assembled {len(en_files)} fragment(s) and the [Unreleased] notes "
            f"under ## [{version}] - {date}"
        )
    return wrote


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
        help="Exit 1 when fragments remain (they are paired, so both changelogs must receive them). "
        "Warn when a version heading exists in only one changelog.",
    )
    args = parser.parse_args(argv)

    try:
        if args.check:
            files = _validate()
            print(f"changelog fragments OK ({len(files)} paired)")
            return 0
        if args.pending or args.require_assembled:
            files = _validate()
            if args.require_assembled:
                mismatch = one_sided_version_warning(
                    EN_CHANGELOG.read_text(encoding="utf-8"),
                    RU_CHANGELOG.read_text(encoding="utf-8"),
                )
                if mismatch:
                    print(mismatch, file=sys.stderr)
            if not files:
                print("No changelog fragments waiting.")
                return 0
            names = ", ".join(path.name for path in files)
            command = "python tools/changelog/assemble.py --version <version>"
            print(f"Changelog fragments waiting: {names}")
            print(f"Assemble them under the release heading, then commit: {command}")
            if args.require_assembled:
                print(
                    "Fragments are paired, so both changelogs must receive them. "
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
