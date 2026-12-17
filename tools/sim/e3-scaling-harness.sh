#!/usr/bin/env bash
# E3 in-JVM Monte Carlo scaling harness (honest — no SLA / efficiency claim).
#
# Runs FIXED MC with useParallel against private thread pools of size 1,2,4,…
# and prints wall time + speedup vs sequential. Single host only.
#
# Usage (from repo root):
#   ./tools/sim/e3-scaling-harness.sh
#   REPS=40 THREADS="1 2 4 8" ./tools/sim/e3-scaling-harness.sh
#
# Requires JDK 17–27. Opt-in: not part of pr-fast.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
cd "$ROOT"

REPS="${REPS:-24}"
THREADS="${THREADS:-1 2 4}"
BASE_SEED="${BASE_SEED:-42}"

echo "# E3 scaling harness — no SLA claim"
echo "# host=$(hostname 2>/dev/null || echo unknown) cpus=$(getconf _NPROCESSORS_ONLN 2>/dev/null || echo '?')"
echo "# reps=$REPS threads=[$THREADS] baseSeed=$BASE_SEED"
echo "#"

export ISPF_E3_SCALING=1
export ISPF_E3_SCALING_REPS="$REPS"
export ISPF_E3_SCALING_THREADS="$THREADS"
export ISPF_E3_SCALING_SEED="$BASE_SEED"

./gradlew -q :packages:ispf-plugin-sim:test -PincludeTags=benchmark \
  --tests com.ispf.plugin.sim.experiment.E3ScalingHarnessTest

echo "#"
echo "# Done. Speeds are local wall-clock ratios only — not a 32-core SSP claim."
