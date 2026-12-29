import json
import runpy
import subprocess
import unittest
from pathlib import Path
from unittest.mock import patch


dashboard = runpy.run_path(str(Path(__file__).with_name("ci-dashboard.py")))


def result(value):
    return subprocess.CompletedProcess(["gh"], 0, stdout=json.dumps(value))


class DashboardTest(unittest.TestCase):
    @patch("subprocess.run")
    def test_push_acknowledgements_do_not_mask_failures(self, gh):
        gh.return_value = result(
            [{"event": "push", "conclusion": "success"}] * 12
            + [{"event": "schedule", "conclusion": "failure", "headSha": "abc"}] * 8
        )
        row = dashboard["summarize_workflow"]("nightly.yml", "nightly")
        self.assertEqual((row["sample_size"], row["success_rate_pct"]), (8, 0))
        args = gh.call_args.args[0]
        self.assertEqual(args[args.index("--event") + 1], "schedule")
        self.assertTrue(gh.call_args.kwargs["check"])

    @patch("subprocess.run")
    def test_skip_is_not_a_live_pass(self, gh):
        gh.side_effect = [
            result([{"databaseId": 1, "event": "schedule", "conclusion": "success"}]),
            result({"jobs": [{"name": "live-smoke", "conclusion": "skipped"}]}),
        ]
        row = dashboard["summarize_workflow"]("e2e-live.yml", "live")
        self.assertEqual((row["excluded"], row["sample_size"]), (1, 0))
        self.assertIsNone(row["success_rate_pct"])

    @patch("subprocess.run")
    def test_live_job_missing_or_view_failure(self, gh):
        runs = result([{"databaseId": 1, "event": "schedule", "conclusion": "success"}])
        gh.side_effect = [runs, result({"jobs": [{"name": "renamed"}]})]
        with self.assertRaisesRegex(ValueError, "live-smoke"):
            dashboard["summarize_workflow"]("e2e-live.yml", "live")
        gh.side_effect = [runs, subprocess.CalledProcessError(1, "gh")]
        with self.assertRaises(subprocess.CalledProcessError):
            dashboard["summarize_workflow"]("e2e-live.yml", "live")

    @patch("subprocess.run")
    def test_render_evidence(self, gh):
        gh.return_value = result([{"event": "schedule", "conclusion": "success", "headSha": "abcd"},
                                  {"event": "schedule", "conclusion": "skipped"}])
        row = dashboard["summarize_workflow"]("nightly.yml", "nightly")
        report = {"generated_at": "today", "workflows": [row]}
        self.assertIn("abcd · skipped=1", dashboard["render_markdown"](report))
        self.assertIn("abcd · пропущено=1", dashboard["render_markdown_ru"](report))

    @patch("subprocess.run")
    def test_invalid_or_empty_evidence_fails(self, gh):
        for error in (subprocess.CalledProcessError(1, "gh"), subprocess.TimeoutExpired("gh", 60),
                      FileNotFoundError("gh")):
            gh.side_effect = error
            self.assertEqual(dashboard["main"](), 1)
        gh.side_effect = None
        for response in (result([]), subprocess.CompletedProcess(["gh"], 0, stdout="bad")):
            gh.return_value = response
            self.assertEqual(dashboard["main"](), 1)


if __name__ == "__main__":
    unittest.main()
