import unittest
from pathlib import Path
from unittest.mock import patch

import candidate_smoke
import promote_candidate as promotion

DIGEST = "sha256:" + "1" * 64


class CandidateTest(unittest.TestCase):
    @patch("candidate_smoke.request", side_effect=[{"status": "UP"}, {"version": "old"}])
    def test_wrong_version_stops_before_login(self, request):
        with self.assertRaisesRegex(RuntimeError, "version"):
            candidate_smoke.check(8080, "new")
        self.assertEqual(request.call_count, 2)

    @patch("promote_candidate.subprocess.run")
    @patch("promote_candidate.inspect", return_value="another")
    def test_conflicting_version_is_never_replaced(self, inspect, run):
        with self.assertRaises(ValueError):
            promotion.promote("image", "1.0.0", DIGEST)
        run.assert_not_called()

    @patch("promote_candidate.subprocess.run")
    @patch("promote_candidate.inspect", side_effect=[None, "different"])
    def test_failed_verification_stops_latest(self, inspect, run):
        with self.assertRaises(RuntimeError):
            promotion.promote("image", "1.0.0", DIGEST)
        self.assertEqual(run.call_count, 1)
        self.assertIn("image:1.0.0", run.call_args.args[0])

    @patch("promote_candidate.subprocess.run")
    @patch("promote_candidate.inspect", side_effect=[None, DIGEST, DIGEST])
    def test_same_digest_for_both_tags(self, inspect, run):
        promotion.promote("image", "1.0.0", DIGEST)
        for call, tag in zip(run.call_args_list, ["1.0.0", "latest"], strict=True):
            self.assertEqual(call.args[0][-2:], ["image:" + tag, "image@" + DIGEST])

    def test_smoke_and_signature_before_tags(self):
        workflow = (Path(__file__).resolve().parents[2] / ".github/workflows/release.yml").read_text()
        steps = ["tags: ${{ steps.ver.outputs.image }}:candidate-", "check-candidate.sh", "cosign sign", "cosign verify", "promote_candidate.py",
                 "gh release create"]
        indices = [workflow.index(step) for step in steps]
        self.assertEqual(indices, sorted(indices))
        self.assertNotIn("}}:latest", workflow)
        script = Path(__file__).with_name("check-candidate.sh").read_text()
        self.assertIn("docker logs --tail 200", script)
        self.assertIn("candidate_smoke.py", script)
        self.assertIn("candidate-ui.mjs", script)
        self.assertNotIn("--certificate-identity-regexp", workflow)


if __name__ == "__main__":
    unittest.main()
