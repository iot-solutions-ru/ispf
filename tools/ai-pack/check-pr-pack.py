#!/usr/bin/env python3
"""Guard the committed AI context pack on a pull request.

The two committed copies must be byte-identical. A pull request must not change
either file: the Context pack workflow rewrites the pair on ``main``. Building
the pack from the branch (``build.py --check`` and Gradle ``buildContextPack``)
is separate and does not require these files to be current.

The branch ``automation/context-pack`` is the only pull request allowed to
change the files, and only when that branch is in this repository. A fork pull
request that reuses the branch name is rejected. The workflow opens the branch
with the ``CONTEXT_PACK_TOKEN`` secret when ``main`` rejects a direct push, so
the author is that token's user, not necessarily ``github-actions[bot]``. A
``GITHUB_TOKEN`` pull request is not used: it would not run pull-request
workflows.
"""

from __future__ import annotations

import json
import os
import sys
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import build as pack_build  # noqa: E402

AUTOMATION_BRANCH = "automation/context-pack"
AUTOMATION_AUTHOR = "github-actions[bot]"


def copies_identical(root: Path) -> str | None:
    blobs: list[bytes] = []
    for rel in pack_build.COMMITTED_PACK_RELATIVE:
        path = root / rel
        if not path.is_file():
            return f"missing committed context pack: {rel}"
        blobs.append(path.read_bytes())
    if blobs[0] != blobs[1]:
        return (
            "committed context pack copies differ: "
            + " and ".join(pack_build.COMMITTED_PACK_RELATIVE)
        )
    return None


def _same_repository(head_repo: str, base_repo: str) -> bool:
    """True when the pull request head is this repository, not a fork."""
    head = head_repo.strip().casefold()
    base = base_repo.strip().casefold()
    return bool(head) and head == base


def pack_paths_in_diff(
    changed_paths: list[str],
    head_ref: str,
    author: str,
    head_repo: str = "",
    base_repo: str = "",
) -> list[str]:
    """Paths in ``changed_paths`` that a normal pull request must not touch.

    ``author`` is kept for callers. ``automation/context-pack`` is exempt only
    when ``head_repo`` is this repository (``base_repo``). A fork can reuse the
    branch name; ``github.head_ref`` does not include the owner. A missing head
    repository is not exempt.
    """
    del author
    banned = set(pack_build.COMMITTED_PACK_RELATIVE)
    hit = [path for path in changed_paths if path in banned]
    if not hit:
        return []
    if head_ref == AUTOMATION_BRANCH and _same_repository(head_repo, base_repo):
        return []
    return hit


def _next_link(header: str) -> str | None:
    for part in header.split(","):
        part = part.strip()
        if part.endswith('rel="next"') and part.startswith("<"):
            return part[1 : part.index(">")]
    return None


def pull_request_paths(repo: str, number: str, token: str) -> list[str]:
    """Filenames changed in the pull request (the merge-base diff, not the tip of main)."""
    paths: list[str] = []
    url: str | None = f"https://api.github.com/repos/{repo}/pulls/{number}/files?per_page=100"
    while url:
        request = urllib.request.Request(
            url,
            headers={
                "Accept": "application/vnd.github+json",
                "Authorization": f"Bearer {token}",
                "User-Agent": "ispf-check-pr-pack",
                "X-GitHub-Api-Version": "2022-11-28",
            },
        )
        with urllib.request.urlopen(request) as response:
            body = json.loads(response.read().decode("utf-8"))
            link = response.headers.get("Link", "")
        for item in body:
            paths.append(item["filename"])
            previous = item.get("previous_filename")
            if previous:
                paths.append(previous)
        url = _next_link(link)
    return paths


def main(argv: list[str] | None = None) -> int:
    del argv
    root = pack_build.ROOT
    mismatch = copies_identical(root)
    if mismatch:
        print(mismatch, file=sys.stderr)
        print(
            "The two committed copies are one document. "
            "Do not edit them in a pull request; the Context pack workflow keeps them in sync on main.",
            file=sys.stderr,
        )
        return 1

    number = os.environ.get("PR_NUMBER", "").strip()
    if not number or number == "null":
        print("committed context pack copies match; no pull request to check")
        return 0

    token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN") or ""
    repo = os.environ.get("GITHUB_REPOSITORY", "").strip()
    if not token or not repo:
        print("PR_NUMBER is set but GH_TOKEN and GITHUB_REPOSITORY are required", file=sys.stderr)
        return 1

    changed = pull_request_paths(repo, number, token)
    hit = pack_paths_in_diff(
        changed,
        os.environ.get("PR_HEAD_REF", ""),
        os.environ.get("PR_AUTHOR", ""),
        os.environ.get("PR_HEAD_REPO", ""),
        repo,
    )
    if hit:
        print(
            "This pull request changes the committed AI context pack:\n  " + "\n  ".join(hit),
            file=sys.stderr,
        )
        print(
            "Do not commit a regenerated pack. Pull-request CI builds it from the branch "
            "(`python tools/ai-pack/build.py --check`, Gradle `buildContextPack` into `build/generated/`). "
            "The Context pack workflow commits both copies on main.",
            file=sys.stderr,
        )
        return 1

    sys.path.insert(0, str(root / "tools" / "changelog"))
    import assemble as changelog  # noqa: E402

    note = changelog.changelog_note_satisfied(changed)
    # A fragment satisfies the changelog note. A direct edit of CHANGELOG.md or
    # docs/ru/changelog.md still counts. Missing notes are not a failure: the
    # note is for user-visible changes, not for every pull request.
    print(f"changelog note: {note}")
    if note == "none":
        print(
            "No changelog fragment in this pull request. "
            "User-visible changes need changelog.d/<name>.md and docs/ru/changelog.d/<name>.md."
        )
    print("committed context pack was not regenerated in this pull request")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
