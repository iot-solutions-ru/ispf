#!/usr/bin/env python3
"""Unit tests for tools/changelog/assemble.py. Does not edit the real changelogs."""

from __future__ import annotations

import contextlib
import importlib.util
import io
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
spec = importlib.util.spec_from_file_location("assemble", Path(__file__).with_name("assemble.py"))
assemble = importlib.util.module_from_spec(spec)
assert spec.loader is not None
spec.loader.exec_module(assemble)

EN_TEMPLATE = """# Changelog

## [Unreleased]

### Added

- already noted

## [1.0.19] - 2026-11-29

### Added

- previous

[Unreleased]: https://github.com/iot-solutions-ru/ispf/compare/v1.0.0...HEAD
[1.0.19]: https://github.com/iot-solutions-ru/ispf/compare/v1.0.0...v1.0.19
"""

RU_TEMPLATE = """# Журнал

## [Unreleased]

### Добавлено

- уже было

## [1.0.19] - 2026-11-29

### Добавлено

- прошлое
"""


class AssembleTest(unittest.TestCase):
    def setUp(self) -> None:
        self._saved = (
            assemble.EN_DIR,
            assemble.RU_DIR,
            assemble.EN_CHANGELOG,
            assemble.RU_CHANGELOG,
            assemble.ROOT,
        )
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name)
        assemble.ROOT = root
        assemble.EN_DIR = root / "changelog.d"
        assemble.RU_DIR = root / "docs" / "ru" / "changelog.d"
        assemble.EN_CHANGELOG = root / "CHANGELOG.md"
        assemble.RU_CHANGELOG = root / "docs" / "ru" / "changelog.md"
        assemble.EN_DIR.mkdir(parents=True)
        assemble.RU_DIR.mkdir(parents=True)
        assemble.EN_CHANGELOG.write_text(EN_TEMPLATE, encoding="utf-8")
        assemble.RU_CHANGELOG.parent.mkdir(parents=True, exist_ok=True)
        assemble.RU_CHANGELOG.write_text(RU_TEMPLATE, encoding="utf-8")

    def tearDown(self) -> None:
        (
            assemble.EN_DIR,
            assemble.RU_DIR,
            assemble.EN_CHANGELOG,
            assemble.RU_CHANGELOG,
            assemble.ROOT,
        ) = self._saved
        self.tmp.cleanup()

    def _write_pair(self, name: str, en: str, ru: str) -> None:
        (assemble.EN_DIR / name).write_text(en, encoding="utf-8")
        (assemble.RU_DIR / name).write_text(ru, encoding="utf-8")

    def test_assemble_inserts_under_release_heading_and_deletes_fragments(self) -> None:
        self._write_pair(
            "changed-topic.md",
            "### Changed\n\n- English note.\n",
            "### Изменено\n\n- Русская заметка.\n",
        )
        self._write_pair(
            "fixed-other.md",
            "### Fixed\n\n- English fix.\n",
            "### Исправлено\n\n- Русское исправление.\n",
        )
        (assemble.EN_DIR / "README.md").write_text("### Added\n\n- not a fragment\n", encoding="utf-8")

        self.assertTrue(assemble.assemble("1.2.3", "2026-12-03", dry_run=False))

        en = assemble.EN_CHANGELOG.read_text(encoding="utf-8")
        ru = assemble.RU_CHANGELOG.read_text(encoding="utf-8")
        self.assertLess(en.index("## [Unreleased]"), en.index("## [1.2.3] - 2026-12-03"))
        self.assertLess(en.index("## [1.2.3] - 2026-12-03"), en.index("## [1.0.19]"))
        self.assertEqual(assemble.unreleased_body(en), "")
        self.assertEqual(assemble.unreleased_body(ru), "")
        version_block = en[en.index("## [1.2.3]") : en.index("## [1.0.19]")]
        self.assertIn("- already noted", version_block)
        self.assertIn("### Changed\n\n- English note.", version_block)
        self.assertIn("### Fixed\n\n- English fix.", version_block)
        self.assertNotIn("Русская", en)
        self.assertNotIn("not a fragment", en)
        self.assertIn("[1.2.3]: https://github.com/iot-solutions-ru/ispf/compare/v1.0.19...v1.2.3", en)
        ru_block = ru[ru.index("## [1.2.3]") : ru.index("## [1.0.19]")]
        self.assertIn("- уже было", ru_block)
        self.assertIn("- Русская заметка.", ru_block)
        self.assertIn("### Исправлено", ru_block)
        self.assertNotIn("[1.2.3]:", ru)
        self.assertFalse((assemble.EN_DIR / "changed-topic.md").exists())
        self.assertFalse((assemble.RU_DIR / "fixed-other.md").exists())
        self.assertTrue((assemble.EN_DIR / "README.md").exists())

    def test_dry_run_keeps_fragments(self) -> None:
        self._write_pair(
            "added-one.md",
            "### Added\n\n- One.\n",
            "### Добавлено\n\n- Один.\n",
        )
        before = assemble.EN_CHANGELOG.read_text(encoding="utf-8")
        self.assertFalse(assemble.assemble("1.2.3", "2026-12-03", dry_run=True))
        self.assertEqual(before, assemble.EN_CHANGELOG.read_text(encoding="utf-8"))
        self.assertTrue((assemble.EN_DIR / "added-one.md").exists())

    def _empty_unreleased(self) -> None:
        assemble.EN_CHANGELOG.write_text(
            EN_TEMPLATE.replace("### Added\n\n- already noted\n\n", ""),
            encoding="utf-8",
        )
        assemble.RU_CHANGELOG.write_text(
            RU_TEMPLATE.replace("### Добавлено\n\n- уже было\n\n", ""),
            encoding="utf-8",
        )

    def test_no_fragments_and_empty_unreleased_is_a_no_op(self) -> None:
        self._empty_unreleased()
        before = assemble.EN_CHANGELOG.read_text(encoding="utf-8")
        self.assertFalse(assemble.assemble("1.2.3", "2026-12-03", dry_run=False))
        self.assertEqual(before, assemble.EN_CHANGELOG.read_text(encoding="utf-8"))

    def test_existing_unreleased_notes_move_into_the_version(self) -> None:
        self._write_pair(
            "added-new.md",
            "### Added\n\n- New added.\n",
            "### Добавлено\n\n- Новое.\n",
        )
        self.assertTrue(assemble.assemble("1.2.3", "2026-12-03", dry_run=False))
        en = assemble.EN_CHANGELOG.read_text(encoding="utf-8")
        self.assertEqual(assemble.unreleased_body(en), "")
        block = en[en.index("## [1.2.3]") : en.index("## [1.0.19]")]
        self.assertLess(block.index("- New added."), block.index("- already noted"))
        self.assertNotIn("- already noted", en[: en.index("## [1.2.3]")])

    def test_empty_unreleased_keeps_only_fragments(self) -> None:
        self._empty_unreleased()
        self._write_pair(
            "added-one.md",
            "### Added\n\n- Only fragment.\n",
            "### Добавлено\n\n- Только фрагмент.\n",
        )
        self.assertTrue(assemble.assemble("1.2.3", "2026-12-03", dry_run=False))
        en = assemble.EN_CHANGELOG.read_text(encoding="utf-8")
        ru = assemble.RU_CHANGELOG.read_text(encoding="utf-8")
        self.assertEqual(assemble.unreleased_body(en), "")
        self.assertEqual(assemble.unreleased_body(ru), "")
        block = en[en.index("## [1.2.3]") : en.index("## [1.0.19]")]
        self.assertIn("- Only fragment.", block)
        self.assertNotIn("already noted", en)
        self.assertIn("- Только фрагмент.", ru[ru.index("## [1.2.3]") : ru.index("## [1.0.19]")])

    def test_unreleased_notes_without_fragments_still_ship(self) -> None:
        self.assertTrue(assemble.assemble("1.2.3", "2026-12-03", dry_run=False))
        en = assemble.EN_CHANGELOG.read_text(encoding="utf-8")
        self.assertEqual(assemble.unreleased_body(en), "")
        block = en[en.index("## [1.2.3]") : en.index("## [1.0.19]")]
        self.assertIn("- already noted", block)

    def test_one_language_does_not_get_an_empty_version_heading(self) -> None:
        assemble.RU_CHANGELOG.write_text(
            RU_TEMPLATE.replace("### Добавлено\n\n- уже было\n\n", ""),
            encoding="utf-8",
        )
        self.assertTrue(assemble.assemble("1.2.3", "2026-12-03", dry_run=False))
        en = assemble.EN_CHANGELOG.read_text(encoding="utf-8")
        ru = assemble.RU_CHANGELOG.read_text(encoding="utf-8")
        self.assertIn("- already noted", en[en.index("## [1.2.3]") : en.index("## [1.0.19]")])
        self.assertNotIn("## [1.2.3]", ru)
        self.assertEqual(assemble.unreleased_body(en), "")
        ru = ru.replace("## [Unreleased]\n", "## [Unreleased]\n\n### Добавлено\n\n- Позже.\n\n", 1)
        assemble.RU_CHANGELOG.write_text(ru, encoding="utf-8")
        self.assertTrue(assemble.assemble("1.2.3", "2026-12-03", dry_run=False))
        ru = assemble.RU_CHANGELOG.read_text(encoding="utf-8")
        en_again = assemble.EN_CHANGELOG.read_text(encoding="utf-8")
        self.assertEqual(en_again, en)
        self.assertEqual(en_again.count("## [1.2.3]"), 1)
        self.assertIn("- Позже.", ru[ru.index("## [1.2.3]") : ru.index("## [1.0.19]")])
        self.assertEqual(assemble.unreleased_body(ru), "")
        self.assertEqual(ru.count("## [1.2.3]"), 1)

    def test_failure_writes_neither_changelog(self) -> None:
        self._write_pair(
            "added-one.md",
            "### Added\n\n- English fragment.\n",
            "### Добавлено\n\n- Русский фрагмент.\n",
        )
        ru = assemble.RU_CHANGELOG.read_text(encoding="utf-8").replace(
            "## [1.0.19]",
            "## [1.2.3] - 2026-12-01\n\n### Добавлено\n\n- Уже собрано.\n\n## [1.0.19]",
            1,
        )
        assemble.RU_CHANGELOG.write_text(ru, encoding="utf-8")
        before_en = assemble.EN_CHANGELOG.read_text(encoding="utf-8")
        before_ru = assemble.RU_CHANGELOG.read_text(encoding="utf-8")
        with self.assertRaises(assemble.FragmentError):
            assemble.assemble("1.2.3", "2026-12-03", dry_run=False)
        self.assertEqual(assemble.EN_CHANGELOG.read_text(encoding="utf-8"), before_en)
        self.assertEqual(assemble.RU_CHANGELOG.read_text(encoding="utf-8"), before_ru)
        self.assertTrue((assemble.EN_DIR / "added-one.md").exists())
        self.assertTrue((assemble.RU_DIR / "added-one.md").exists())

    def test_empty_category_stub_does_not_create_version_heading(self) -> None:
        assemble.EN_CHANGELOG.write_text(
            EN_TEMPLATE.replace("### Added\n\n- already noted\n\n", "### Added\n\n"),
            encoding="utf-8",
        )
        assemble.RU_CHANGELOG.write_text(
            RU_TEMPLATE.replace("### Добавлено\n\n- уже было\n\n", "### Добавлено\n\n"),
            encoding="utf-8",
        )
        self.assertFalse(assemble.assemble("1.2.3", "2026-12-03", dry_run=False))
        en = assemble.EN_CHANGELOG.read_text(encoding="utf-8")
        ru = assemble.RU_CHANGELOG.read_text(encoding="utf-8")
        self.assertNotIn("## [1.2.3]", en)
        self.assertNotIn("## [1.2.3]", ru)

    def test_dry_run_does_not_print_a_trailing_separator(self) -> None:
        self._write_pair(
            "added-one.md",
            "### Added\n\n- One.\n",
            "### Добавлено\n\n- Один.\n",
        )
        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            self.assertFalse(assemble.assemble("1.2.3", "2026-12-03", dry_run=True))
        text = stdout.getvalue().strip()
        self.assertIn("\n---\n", text)
        self.assertFalse(text.endswith("---"))
        self.assertEqual(text.count("---"), 1)

    def test_require_assembled_warns_when_version_is_only_in_one_changelog(self) -> None:
        assemble.RU_CHANGELOG.write_text(
            RU_TEMPLATE.replace("### Добавлено\n\n- уже было\n\n", ""),
            encoding="utf-8",
        )
        self.assertTrue(assemble.assemble("1.2.3", "2026-12-03", dry_run=False))
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            code = assemble.main(["--require-assembled"])
        self.assertEqual(code, 0)
        warning = stderr.getvalue()
        self.assertIn("## [1.2.3]", warning)
        self.assertIn("only one changelog", warning)
        # 1.0.19 is in both templates, so the warning names only the one-sided heading.
        self.assertNotRegex(warning, r"## \[1\.0\.19\]")

    def test_duplicate_version_is_rejected(self) -> None:
        self._write_pair(
            "added-one.md",
            "### Added\n\n- One.\n",
            "### Добавлено\n\n- Один.\n",
        )
        with self.assertRaises(assemble.FragmentError):
            assemble.assemble("1.0.19", "2026-12-03", dry_run=False)

    def test_unpaired_fragment_is_rejected(self) -> None:
        (assemble.EN_DIR / "added-one.md").write_text("### Added\n\n- One.\n", encoding="utf-8")
        with self.assertRaises(assemble.FragmentError) as caught:
            assemble.paired_fragments()
        self.assertIn("docs/ru/changelog.d/added-one.md", str(caught.exception))

    def test_unknown_category_and_missing_bullet(self) -> None:
        path = assemble.EN_DIR / "added-one.md"
        path.write_text("### Whatever\n\n- No.\n", encoding="utf-8")
        with self.assertRaises(assemble.FragmentError):
            assemble.parse_fragment(path.read_text(encoding="utf-8"), Path("changelog.d/added-one.md"))
        path.write_text("### Added\n\nNo bullet here.\n", encoding="utf-8")
        with self.assertRaises(assemble.FragmentError):
            assemble.parse_fragment(path.read_text(encoding="utf-8"), Path("changelog.d/added-one.md"))

    def test_fragments_merge_in_filename_order(self) -> None:
        self._write_pair("added-b.md", "### Added\n\n- Beta.\n", "### Добавлено\n\n- Бета.\n")
        self._write_pair("added-a.md", "### Added\n\n- Alpha.\n", "### Добавлено\n\n- Альфа.\n")
        assemble.assemble("1.2.4", "2026-12-03", dry_run=False)
        en = assemble.EN_CHANGELOG.read_text(encoding="utf-8")
        self.assertLess(en.index("- Alpha."), en.index("- Beta."))

    def test_require_assembled_fails_while_fragments_exist(self) -> None:
        self._write_pair(
            "added-one.md",
            "### Added\n\n- One.\n",
            "### Добавлено\n\n- Один.\n",
        )
        self.assertEqual(assemble.main(["--require-assembled"]), 1)
        self.assertEqual(assemble.main(["--pending"]), 0)
        self.assertEqual(assemble.main(["--check"]), 0)

    def test_note_satisfied_by_fragment_or_legacy_edit(self) -> None:
        self.assertEqual(
            assemble.changelog_note_satisfied(["changelog.d/added-one.md", "src/App.java"]),
            "fragment",
        )
        self.assertEqual(
            assemble.changelog_note_satisfied(["docs/ru/changelog.d/added-one.md"]),
            "fragment",
        )
        self.assertEqual(assemble.changelog_note_satisfied(["CHANGELOG.md"]), "legacy")
        self.assertEqual(assemble.changelog_note_satisfied(["docs/ru/changelog.md"]), "legacy")
        self.assertEqual(
            assemble.changelog_note_satisfied(["changelog.d/README.md", "CHANGELOG.md"]),
            "legacy",
        )
        self.assertEqual(assemble.changelog_note_satisfied(["README.md"]), "none")


if __name__ == "__main__":
    raise SystemExit(unittest.main())
