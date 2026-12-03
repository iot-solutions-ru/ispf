#!/usr/bin/env python3
"""Unit tests for context-pack publish and pull-request guards."""

from __future__ import annotations

import importlib.util
import json
import tempfile
import unittest
from pathlib import Path


def _load(name: str, filename: str):
    path = Path(__file__).with_name(filename)
    spec = importlib.util.spec_from_file_location(name, path)
    module = importlib.util.module_from_spec(spec)
    assert spec.loader is not None
    spec.loader.exec_module(module)
    return module


publish = _load("publish_committed_pack", "publish-committed-pack.py")
guard = _load("check_pr_pack", "check-pr-pack.py")
pack_build = publish.pack_build


def _pack(stamp: str, note: str = "same") -> dict:
    return {
        "generatedAt": stamp,
        "contentSha256": "hash-" + stamp,
        "contextPackVersion": "ispf-1.0.19",
        "note": note,
        "docChunks": [{"embedding": [0.5, -0.25, 0.0]}],
    }


class PublishTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        for rel in pack_build.COMMITTED_PACK_RELATIVE:
            path = self.root / rel
            path.parent.mkdir(parents=True, exist_ok=True)

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def _write_both(self, pack: dict) -> None:
        text = pack_build.serialize_pack(pack)
        for rel in pack_build.COMMITTED_PACK_RELATIVE:
            (self.root / rel).write_text(text, encoding="utf-8")

    def test_timestamp_only_rebuild_does_not_rewrite(self) -> None:
        self._write_both(_pack("2026-01-01T00:00:00+00:00"))
        before = [(self.root / rel).read_bytes() for rel in pack_build.COMMITTED_PACK_RELATIVE]
        fresh = _pack("2026-12-03T00:00:00+00:00")
        self.assertFalse(publish.copies_need_write(self.root, fresh))
        self.assertFalse(publish.publish(self.root, fresh))
        after = [(self.root / rel).read_bytes() for rel in pack_build.COMMITTED_PACK_RELATIVE]
        self.assertEqual(before, after)

    def test_payload_change_rewrites_both_copies(self) -> None:
        self._write_both(_pack("2026-01-01T00:00:00+00:00", note="old"))
        fresh = _pack("2026-12-03T00:00:00+00:00", note="new")
        self.assertTrue(publish.publish(self.root, fresh))
        blobs = [(self.root / rel).read_bytes() for rel in pack_build.COMMITTED_PACK_RELATIVE]
        self.assertEqual(blobs[0], blobs[1])
        loaded = json.loads(blobs[0].decode("utf-8"))
        self.assertEqual(loaded["note"], "new")
        self.assertEqual(loaded["generatedAt"], fresh["generatedAt"])
        self.assertEqual(loaded["contentSha256"], fresh["contentSha256"])

    def test_divergent_copies_are_rewritten_even_when_one_matches(self) -> None:
        fresh = _pack("2026-12-03T00:00:00+00:00")
        text = pack_build.serialize_pack(fresh)
        paths = [self.root / rel for rel in pack_build.COMMITTED_PACK_RELATIVE]
        paths[0].write_text(text, encoding="utf-8")
        paths[1].write_text(text + "\n", encoding="utf-8")
        self.assertTrue(publish.copies_need_write(self.root, fresh))
        self.assertTrue(publish.publish(self.root, fresh))
        self.assertEqual(paths[0].read_bytes(), paths[1].read_bytes())

    def test_missing_copy_is_written(self) -> None:
        fresh = _pack("2026-12-03T00:00:00+00:00")
        self._write_both(fresh)
        (self.root / pack_build.COMMITTED_PACK_RELATIVE[0]).unlink()
        self.assertTrue(publish.publish(self.root, fresh))
        self.assertIsNone(guard.copies_identical(self.root))


class GuardTest(unittest.TestCase):
    def test_policy_rejects_pack_edits_except_the_automation_branch(self) -> None:
        paths = list(pack_build.COMMITTED_PACK_RELATIVE)
        repo = "iot-solutions-ru/ispf"
        self.assertEqual(guard.pack_paths_in_diff(paths, "feature", "octocat", repo, repo), paths)
        # The repository secret that pushes this branch is not github-actions[bot].
        self.assertEqual(
            guard.pack_paths_in_diff(paths, guard.AUTOMATION_BRANCH, "octocat", repo, repo),
            [],
        )
        self.assertEqual(
            guard.pack_paths_in_diff(
                paths, guard.AUTOMATION_BRANCH, guard.AUTOMATION_AUTHOR, repo, repo
            ),
            [],
        )
        # A missing head repository is not exempt: github.head_ref is only a name.
        self.assertEqual(
            guard.pack_paths_in_diff(paths, guard.AUTOMATION_BRANCH, "octocat", "", repo),
            paths,
        )
        self.assertEqual(guard.pack_paths_in_diff(["changelog.d/added-one.md"], "feature", "octocat"), [])

    def test_fork_with_the_automation_branch_name_is_rejected(self) -> None:
        paths = list(pack_build.COMMITTED_PACK_RELATIVE)
        self.assertEqual(
            guard.pack_paths_in_diff(
                paths,
                guard.AUTOMATION_BRANCH,
                "fork-user",
                "fork-user/ispf",
                "iot-solutions-ru/ispf",
            ),
            paths,
        )

    def test_real_copies_match(self) -> None:
        self.assertIsNone(guard.copies_identical(pack_build.ROOT))

    def test_link_header(self) -> None:
        nxt = '<https://example.test/files?page=2>; rel="next", <https://example.test/files?page=3>; rel="last"'
        self.assertEqual(guard._next_link(nxt), "https://example.test/files?page=2")
        self.assertIsNone(guard._next_link('<https://example.test>; rel="last"'))


if __name__ == "__main__":
    raise SystemExit(unittest.main())
