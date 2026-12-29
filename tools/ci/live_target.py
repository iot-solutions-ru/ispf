"""Check configuration without disclosing the endpoint or credentials."""

import os
from pathlib import Path
from urllib.parse import urlsplit


def configured(env):
    url = env.get("E2E_BASE_URL", "")
    if any(char.isspace() for char in url):
        raise ValueError("E2E_BASE_URL must not contain whitespace")
    if not url:
        return False
    target = urlsplit(url)
    if (target.scheme != "https" or not target.hostname or target.hostname.endswith(".invalid")
            or target.username is not None or target.password is not None or target.query or target.fragment):
        raise ValueError("E2E_BASE_URL must be a valid HTTPS deployment URL without credentials")
    return all(env.get(key) for key in ("E2E_USERNAME", "E2E_PASSWORD"))


def main(env):
    ready = configured(env)
    with Path(env["GITHUB_OUTPUT"]).open("a", encoding="utf-8") as output:
        output.write(f"ready={str(ready).lower()}\n")
    if not ready:
        message = "Live smoke skipped. Set the E2E_BASE_URL variable and E2E_USERNAME and E2E_PASSWORD secrets."
        with Path(env["GITHUB_STEP_SUMMARY"]).open("a", encoding="utf-8") as summary:
            summary.write(message + "\n")
        print("::warning::" + message)
        if env.get("GITHUB_EVENT_NAME") == "workflow_dispatch":
            raise SystemExit("A manual live test requires a configured target and credentials")


if __name__ == "__main__":
    main(os.environ)
