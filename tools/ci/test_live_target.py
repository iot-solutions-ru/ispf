import tempfile
import unittest
from pathlib import Path

from live_target import configured, main


class LiveTargetTest(unittest.TestCase):
    target = dict(E2E_BASE_URL="https://demo.example.org", E2E_USERNAME="user", E2E_PASSWORD="fixture")

    def test_configuration(self):
        self.assertTrue(configured(self.target))
        for key in self.target:
            self.assertFalse(configured({**self.target, key: ""}))

    def test_invalid_targets(self):
        for url in (" https://demo.example.org", "https://ispf.example.invalid", "http://demo.example.org", "https://test@demo.example.org"):
            with self.assertRaises(ValueError):
                configured({**self.target, "E2E_BASE_URL": url})

    def test_schedule_reports_skip_but_manual_run_fails(self):
        with tempfile.TemporaryDirectory() as tmp:
            env = {"GITHUB_OUTPUT": Path(tmp) / "out", "GITHUB_STEP_SUMMARY": Path(tmp) / "summary"}
            env["GITHUB_OUTPUT"].write_text("before=1\n")
            env["GITHUB_STEP_SUMMARY"].write_text("first line\n")
            main(env)
            self.assertTrue(env["GITHUB_OUTPUT"].read_text().startswith("before=1\n"))
            self.assertTrue(env["GITHUB_STEP_SUMMARY"].read_text().startswith("first line\n"))
            self.assertIn("ready=false", env["GITHUB_OUTPUT"].read_text())
            self.assertIn("skipped", env["GITHUB_STEP_SUMMARY"].read_text())
            with self.assertRaises(SystemExit):
                main({**env, "GITHUB_EVENT_NAME": "workflow_dispatch"})


if __name__ == "__main__":
    unittest.main()
