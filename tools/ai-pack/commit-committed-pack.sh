#!/usr/bin/env bash
# Regenerate the committed AI context pack and publish it to main when the
# payload changed. For GitHub Actions, on a checkout of main, with a
# push-capable origin. If main rejects the push, retry once on the latest
# main, then open or update the pull request automation/context-pack.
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

`main` rejected a direct push. This branch is the only pull request that may commit:

- `ai/context/generated/ispf-context-pack.json`
- `packages/ispf-ai-agent/src/main/resources/ai/context-pack.json`

Both files are the same document. Other pull requests must not regenerate them.
EOF
)"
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

echo "Push to main was rejected. Rebuilding on the latest main and retrying once."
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

echo "Push to main is still rejected. Opening pull request automation/context-pack."
open_or_update_pr
