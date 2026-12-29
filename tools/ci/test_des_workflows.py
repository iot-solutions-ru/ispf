"""Ensure both backend suites require the same DES reference engines."""

from pathlib import Path
import unittest


WORKFLOWS = Path(__file__).resolve().parents[2] / ".github" / "workflows"


class DesWorkflowsTest(unittest.TestCase):
    def test_reference_engines_before_gradle(self):
        for name, task in (("ci.yml", "testPrFast"), ("nightly.yml", "testNightlyBackend")):
            with self.subTest(workflow=name):
                workflow = (WORKFLOWS / name).read_text(encoding="utf-8")
                setup = workflow.index("uses: ./.github/actions/setup-des")
                job = workflow[setup:workflow.index(task, setup)]
                required = job.index('ISPF_DES_CROSSCHECK: "1"')
                self.assertLess(required, job.index("gradlew", required))
                self.assertNotRegex(job[:required], r"(?m)^  [a-z][\w-]*:")
                self.assertIn("actions/setup-python@", workflow[:setup])


if __name__ == "__main__":
    unittest.main()
