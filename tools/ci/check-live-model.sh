#!/usr/bin/env bash
set -euo pipefail
if [[ -n "${ISPF_AI_API_KEY:-}" && -n "${ISPF_AI_BASE_URL:-}" ]]; then
  echo "ready=true" >> "$GITHUB_OUTPUT"
  echo "Live model configured. See individual step results for the outcome." >> "$GITHUB_STEP_SUMMARY"
else
  echo "ready=false" >> "$GITHUB_OUTPUT"
  echo "Live model checks skipped. Configure ISPF_AI_API_KEY and ISPF_AI_BASE_URL to run them." >> "$GITHUB_STEP_SUMMARY"
fi
