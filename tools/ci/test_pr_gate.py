import unittest

from pr_gate import failures


class GateTest(unittest.TestCase):
    def setUp(self):
        self.needs = {name: {"result": "success"} for name in (
            "changes", "agent-regression", "marketplace-catalog", "helm-chart",
            "examples-index", "contract-parity",
        )}
        self.flags = dict.fromkeys(("backend", "drivers", "web_console", "tools"), "false")
        self.needs["changes"]["outputs"] = self.flags
        for name in ("backend", "web-console", "driver-packs"):
            self.needs[name] = {"result": "skipped"}

    def test_docs_only(self):
        self.assertEqual(failures(self.needs), [])

    def test_failed_filter_or_missing_output(self):
        for result in ("failure", "cancelled", "skipped"):
            self.needs["changes"]["result"] = result
            self.assertEqual(failures(self.needs), ["changes"])
        self.needs["changes"]["result"] = "success"
        del self.flags["drivers"]
        self.assertTrue(failures(self.needs))

    def test_selected_jobs_cannot_skip(self):
        for flag, jobs in (("backend", ["backend"]), ("drivers", ["driver-packs"]),
                           ("web_console", ["web-console"]), ("tools", ["backend", "web-console"])):
            self.flags[flag] = "true"
            self.assertEqual(failures(self.needs), jobs)
            self.flags[flag] = "false"

    def test_mandatory_job_missing_or_skipped_and_optional_failure(self):
        del self.needs["helm-chart"]
        self.needs["contract-parity"]["result"] = "skipped"
        self.needs["driver-packs"]["result"] = "failure"
        self.assertEqual(failures(self.needs), ["contract-parity", "driver-packs", "helm-chart"])


if __name__ == "__main__":
    unittest.main()
