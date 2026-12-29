#!/usr/bin/env bash
set -euo pipefail
for key in '' fixture-key; do
  for url in '' fixture-url; do
    expected=false
    if [[ -n "$key" && -n "$url" ]]; then expected=true; fi
    actual=$(ISPF_AI_API_KEY="$key" ISPF_AI_BASE_URL="$url" GITHUB_OUTPUT=/dev/stdout \
      GITHUB_STEP_SUMMARY=/dev/null bash tools/ci/check-live-model.sh)
    if [[ "$actual" != "ready=$expected" ]]; then
      echo "model readiness failed (key=${key:-missing} url=${url:-missing}): expected ready=$expected, got $actual" >&2
      exit 1
    fi
    summary=$(ISPF_AI_API_KEY="$key" ISPF_AI_BASE_URL="$url" GITHUB_OUTPUT=/dev/null \
      GITHUB_STEP_SUMMARY=/dev/stdout bash tools/ci/check-live-model.sh)
    expected_message=skipped
    if [[ "$expected" == true ]]; then expected_message=configured; fi
    if [[ "$summary" != *"$expected_message"* ]]; then
      echo "expected summary containing $expected_message, got $summary" >&2
      exit 1
    fi
  done
done
