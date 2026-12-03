#!/usr/bin/env bash
# Regenerate the committed AI context pack and publish it to main when the
# payload changed. For GitHub Actions, on a checkout of main.
#
# A direct push uses the checkout credentials. Those are the repository secret
# CONTEXT_PACK_TOKEN when it is set, otherwise the default GITHUB_TOKEN.
# If main rejects the push and CONTEXT_PACK_TOKEN is unset, this script fails
# and does not open a pull request: a GITHUB_TOKEN pull request does not run
# pull_request workflows, so required checks never appear. When the secret is
# set and main still rejects the push, the script opens automation/context-pack
# with that token, which does run CI.
set -euo pipefail

if [[ "${GITHUB_ACTIONS}" != "true" ]]; then
  echo "tools/ai-pack/commit-committed-pack.sh pushes to main and runs in GitHub Actions." >&2
  exit 1
fi

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"

git config user.name "github-actions[bot]"
git config user.email "41898282+github-actions[bot]@users.noreply.github.com"

publish_status() {
  local line
  line="$(python tools/ai-pack/publish-committed-pack.py)"
  printf '%s\n' "${line}" >&2
  printf '%s\n' "${line}" | awk -F= '/^updated=/{print $2}'
}

commit_pack() {
  git add -- \
    ai/context/generated/ispf-context-pack.json \
    packages/ispf-ai-agent/src/main/resources/ai/context-pack.json
  if git diff --cached --quiet; then
    echo "Nothing staged."
    return 1
  fi
  git commit -m "$(cat <<'EOF'
chore: regenerate AI context pack

Automated by the Context pack workflow. Pull requests do not commit these files.
EOF
)"
}

open_or_update_pr() {
  # Record the remote tip first so --force-with-lease can see it. A missing
  # branch is a normal first push, not a lease failure.
  if git fetch origin "+refs/heads/automation/context-pack:refs/remotes/origin/automation/context-pack"; then
    git push --force-with-lease="refs/heads/automation/context-pack:refs/remotes/origin/automation/context-pack" \
      origin HEAD:automation/context-pack
  else
    git push origin HEAD:automation/context-pack
  fi
  local existing
  existing="$(gh pr list --base main --head automation/context-pack --json number --jq '.[0].number')"
  if [[ -n "${existing}" && "${existing}" != "null" ]]; then
    echo "Updated context-pack pull request #${existing}."
    return 0
  fi
  gh pr create --base main --head automation/context-pack \
    --title "chore: regenerate AI context pack" \
    --body "$(cat <<'EOF'
Automated update of the committed AI context pack.

`main` rejected a direct push. This pull request was opened with the
CONTEXT_PACK_TOKEN secret, not GITHUB_TOKEN, so pull_request workflows run.
This branch is the only pull request that may commit:

- `ai/context/generated/ispf-context-pack.json`
- `packages/ispf-ai-agent/src/main/resources/ai/context-pack.json`

Both files are the same document. Other pull requests must not regenerate them.
EOF
)"
}

explain_rejected_push() {
  cat >&2 <<'EOF'
Direct push to main was rejected (branch protection, or GITHUB_TOKEN is not allowed to push).

This workflow does not open a pull request with GITHUB_TOKEN. That pull request would not run pull_request workflows, so required checks would never appear. "Allow GitHub Actions to create and approve pull requests" does not fix the missing checks.

Set the repository secret CONTEXT_PACK_TOKEN to a fine-grained personal access token or a GitHub App installation token with contents:write on this repository, and pull-requests:write if it must open a pull request. The workflow checks out and pushes with that token, so the push runs workflows. If the token still cannot push to main, it opens or updates pull request automation/context-pack, and that pull request does run CI.

Until the secret is set, this job fails and the committed context pack on main stays as it was. Release JARs are unaffected: Gradle builds a fresh pack into the artifact from the tag.
EOF
}

# Returns 0 when the pack is on main (pushed or already current), 2 when the
# push was rejected, 1 when the build failed.
try_publish() {
  local updated
  if ! updated="$(publish_status)"; then
    echo "Context pack build failed." >&2
    return 1
  fi
  echo "publish updated=${updated}"
  if [[ "${updated}" != "true" ]]; then
    echo "Committed context pack already matches sources."
    return 0
  fi
  if ! commit_pack; then
    echo "Context pack publish reported a change but produced no commit." >&2
    return 1
  fi
  if git push origin HEAD:main; then
    echo "Pushed the context pack to main."
    return 0
  fi
  return 2
}

status=0
try_publish || status=$?
if [[ "${status}" -eq 0 ]]; then
  exit 0
fi
if [[ "${status}" -ne 2 ]]; then
  exit "${status}"
fi
if [[ -z "${CONTEXT_PACK_TOKEN:-}" ]]; then
  explain_rejected_push
  exit 1
fi

echo "Push to main was rejected. Rebuilding on the latest main and retrying with CONTEXT_PACK_TOKEN."
git fetch origin main
git reset --hard origin/main
status=0
try_publish || status=$?
if [[ "${status}" -eq 0 ]]; then
  exit 0
fi
if [[ "${status}" -ne 2 ]]; then
  exit "${status}"
fi

echo "Push to main is still rejected. Opening pull request automation/context-pack with CONTEXT_PACK_TOKEN."
open_or_update_pr
