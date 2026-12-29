import unittest
from pathlib import Path

from unittest.mock import patch

from release_gate import REQUIRED, check_tag, reject_existing_release, verify


class GateTest(unittest.TestCase):
    run_info = dict(databaseId=1, event="schedule", conclusion="success", headSha="abc")

    def jobs(self, _):
        return [{"name": job, "conclusion": "success"} for job in REQUIRED]

    def test_same_commit_and_all_jobs(self):
        self.assertEqual(verify("abc", [self.run_info], self.jobs), 1)

    def test_wrong_commit_ack_or_failure(self):
        for change in (dict(headSha="def"), dict(event="push"), dict(conclusion="failure"),
                       dict(conclusion=None)):
            with self.assertRaises(ValueError):
                verify("abc", [{**self.run_info, **change}], self.jobs)
        with self.assertRaises(ValueError):
            verify("abc", [{**self.run_info, "conclusion": "failure"}, self.run_info], self.jobs)

    def test_partial_suite(self):
        jobs = self.jobs(1)
        jobs[0]["conclusion"] = "skipped"
        with self.assertRaises(ValueError):
            verify("abc", [self.run_info], lambda _: jobs)

    def test_moved_tag_and_annotated_tag(self):
        check_tag("v1", "abc", "")
        check_tag("v1", "abc", "tag refs/tags/v1\nabc refs/tags/v1^{}")
        with self.assertRaises(ValueError):
            check_tag("v1", "abc", "def refs/tags/v1")

    @patch("release_gate.output", return_value="v1.1.0\nv1.0.0\n")
    def test_existing_release_stops_publication(self, output):
        reject_existing_release("v1.2.0")
        with self.assertRaisesRegex(ValueError, "already exists"):
            reject_existing_release("v1.0.0")

    def test_verify_before_upload(self):
        workflow = (Path(__file__).resolve().parents[2] / ".github/workflows/release.yml").read_text()
        self.assertLess(workflow.index("python3 tools/ci/release_gate.py"), workflow.index("docker/build-push-action"))
        self.assertNotIn("--clobber", workflow)


if __name__ == "__main__":
    unittest.main()
