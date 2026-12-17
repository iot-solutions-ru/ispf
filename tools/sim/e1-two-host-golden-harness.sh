#!/usr/bin/env bash
# E1 golden passport recorder for a single host.
# Honest: does NOT perform two-host comparison — second host is not available in agent/CI.
#
# Usage (from repo root):
#   ./tools/sim/e1-two-host-golden-harness.sh
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"

OUT_DIR="$ROOT/docs/evidence/sim"
mkdir -p "$OUT_DIR"

HOST="$(hostname 2>/dev/null || echo unknown-host)"
OS_NAME="$(uname -s 2>/dev/null || echo unknown)"
OS_ARCH="$(uname -m 2>/dev/null || echo unknown)"
JAVA_VER="$(java -version 2>&1 | head -n 1 | tr -d '\r' || echo unknown-java)"
GIT_SHA="$(git rev-parse HEAD 2>/dev/null || echo unknown-sha)"
STAMP="$(date -u +%Y-%m-%dT%H:%M:%SZ 2>/dev/null || echo unknown-time)"

echo "Running GoldenPassportTest on host=$HOST ..."
./gradlew -q :packages:ispf-plugin-sim:test --tests com.ispf.plugin.sim.engine.GoldenPassportTest

ARTIFACT="$ROOT/packages/ispf-plugin-sim/build/test-results/sim-golden-passport.txt"
if [[ ! -f "$ARTIFACT" ]]; then
  # Gradle working dir may place it under package build/
  ARTIFACT="$(find "$ROOT/packages/ispf-plugin-sim" -name 'sim-golden-passport.txt' 2>/dev/null | head -n 1 || true)"
fi

RESULTS_HASH="<HOST_RESULTS_HASH_PLACEHOLDER>"
MODEL_SHA="<HOST_MODEL_SHA_PLACEHOLDER>"
EVENTS="<HOST_EVENTS_PLACEHOLDER>"
if [[ -n "${ARTIFACT:-}" && -f "$ARTIFACT" ]]; then
  # shellcheck disable=SC2002
  line="$(cat "$ARTIFACT" | head -n 1)"
  RESULTS_HASH="$(echo "$line" | sed -n 's/.*resultsHash=\([a-f0-9]*\).*/\1/p')"
  MODEL_SHA="$(echo "$line" | sed -n 's/.*modelSha256=\([a-f0-9]*\).*/\1/p')"
  EVENTS="$(echo "$line" | sed -n 's/.*events=\([0-9]*\).*/\1/p')"
  [[ -z "$RESULTS_HASH" ]] && RESULTS_HASH="<HOST_RESULTS_HASH_PLACEHOLDER>"
  [[ -z "$MODEL_SHA" ]] && MODEL_SHA="<HOST_MODEL_SHA_PLACEHOLDER>"
  [[ -z "$EVENTS" ]] && EVENTS="<HOST_EVENTS_PLACEHOLDER>"
fi

OUT="$OUT_DIR/e1-golden-host-${HOST}.txt"
{
  echo "# E1 golden host record — single host only"
  echo "# Two-host comparison: NOT executed here (fill Host B on a second machine)."
  echo "recordedAtUtc=$STAMP"
  echo "hostname=$HOST"
  echo "osArch=${OS_NAME}/${OS_ARCH}"
  echo "java=$JAVA_VER"
  echo "gitSha=$GIT_SHA"
  echo "modelSha256=$MODEL_SHA"
  echo "resultsHash=$RESULTS_HASH"
  echo "events=$EVENTS"
  echo "hostRole=A_or_B_placeholder"
  echo "peerHostname=<HOST_B_HOSTNAME>"
  echo "peerResultsHash=<HOST_B_RESULTS_HASH>"
  echo "hashesMatch=<YES_OR_NO>"
} > "$OUT"

echo "Wrote $OUT"
echo "Honest note: second host not available in this environment — peer* fields remain placeholders."
