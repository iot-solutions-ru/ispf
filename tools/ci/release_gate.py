"""Accept a completed full run for the release SHA, never a push acknowledgement."""

import json
import os
import subprocess

REQUIRED = {"backend-full", "web-console-full", "cluster-ownership",
            "dependency-vulnerabilities", "agent-regression-nightly"}


def output(*args):
    return subprocess.check_output(args, text=True, timeout=60)


def check_tag(tag, sha, refs):
    # ls-remote returns the peeled commit for annotated tags.
    entries = {ref: commit for commit, ref in (line.split() for line in refs.splitlines())}
    ref = f"refs/tags/{tag}"
    target = entries.get(ref + "^{}", entries.get(ref))
    if target and target != sha:
        raise ValueError(f"{tag} already identifies another commit")


def verify(sha, runs, get_jobs):
    # gh returns newest first. A failed rerun invalidates earlier successes.
    run = next((r for r in runs if r["headSha"] == sha and
                r["event"] in ("schedule", "workflow_dispatch")), None)
    if not run or run["conclusion"] != "success":
        raise ValueError(f"Run CI nightly (full) successfully on {sha} before publishing")
    jobs = get_jobs(run["databaseId"])
    passed = {job["name"] for job in jobs if job["conclusion"] == "success"}
    missing = REQUIRED - passed
    if missing:
        raise ValueError(f"Required release jobs did not pass: {sorted(missing)}")
    return run["databaseId"]


def main():
    sha, tag = os.environ["GITHUB_SHA"], os.environ["RELEASE_TAG"]
    check_tag(tag, sha, output("git", "ls-remote", "--tags", "origin",
                               "refs/tags/" + tag, "refs/tags/" + tag + "^{}"))
    runs = json.loads(output("gh", "run", "list", "--workflow", "nightly.yml",
                             "--commit", sha, "--limit", "100", "--json",
                             "databaseId,headSha,event,conclusion"))
    run_id = verify(sha, runs, lambda run: json.loads(output(
        "gh", "run", "view", str(run), "--json", "jobs"))["jobs"])
    print(f"Verified nightly run {run_id} for {sha} and {tag}")


if __name__ == "__main__":
    main()
