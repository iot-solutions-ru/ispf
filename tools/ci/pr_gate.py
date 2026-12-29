"""Only allow skips explicitly justified by the changed paths."""

import json
import os


def failures(needs):
    if needs.get("changes", {}).get("result") != "success":
        return ["changes"]
    flags = needs["changes"].get("outputs", {})
    for flag in ("backend", "drivers", "web_console", "tools"):
        if flags.get(flag) not in ("true", "false"):
            return ["changes." + flag]
    tools = flags["tools"] == "true"
    conditional = {
        "driver-packs": flags["drivers"] == "true",
        "backend": tools or flags["backend"] == "true",
        "web-console": tools or flags["web_console"] == "true",
    }
    required = {"agent-regression", "marketplace-catalog", "helm-chart",
                "examples-index", "contract-parity"}
    failed = []
    for name in sorted(set(needs) | required | set(conditional)):
        result = needs.get(name, {}).get("result")
        if result == "success" or (result == "skipped" and not conditional.get(name, True)):
            continue
        failed.append(name)
    return failed


if __name__ == "__main__":
    failed_jobs = failures(json.loads(os.environ["NEEDS_JSON"]))
    if failed_jobs:
        raise SystemExit("Failed or missing PR jobs: " + ", ".join(failed_jobs))
    print("All required PR jobs passed")
