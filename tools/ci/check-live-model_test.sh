#!/usr/bin/env bash
set -euo pipefail
for key in '' fixture-key; do
  for url in '' fixture-url; do
    expected=false
    if [[ -n "$key" && -n "$url" ]]; then expected=true; fi
    actual=$(ISPF_AI_API_KEY="$key" ISPF_AI_BASE_URL="$url" GITHUB_OUTPUT=/dev/stdout \
      GITHUB_STEP_SUMMARY=/dev/null bash tools/ci/check-live-model.sh)
    [[ "$actual" == "ready=$expected" ]]
  done
done
