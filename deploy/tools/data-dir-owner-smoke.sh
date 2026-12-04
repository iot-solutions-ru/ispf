#!/usr/bin/env bash
# Temp-dir smoke for ensure_data_dir_owner and check-data-dir.sh (no root, no Docker).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

BIN="$TMP/bin"
DATA="$TMP/data"
mkdir -p "$BIN" "$DATA" "$TMP/install"

cat >"$BIN/find" <<'EOF'
#!/bin/sh
# find "$dir" ! -uid 10001 -print -quit
if [ "${FAKE_FOREIGN:-}" = "1" ]; then
  printf '%s\n' "${FAKE_FOREIGN_PATH:-$1/ui-packs/not-owned}"
fi
exit 0
EOF
cat >"$BIN/chown" <<'EOF'
#!/bin/sh
printf '%s\n' "$*" >>"${CHOWN_LOG:?CHOWN_LOG is required}"
EOF
cat >"$BIN/docker" <<'EOF'
#!/bin/sh
printf '%s\n' "$*" >>"${DOCKER_LOG:?DOCKER_LOG is required}"
if [ "${DOCKER_FAIL:-}" = "1" ]; then
  exit 1
fi
exit 0
EOF
chmod +x "$BIN/find" "$BIN/chown" "$BIN/docker"

export PATH="$BIN:$PATH"
export FAKE_FOREIGN=1
export FAKE_FOREIGN_PATH="$DATA/ui-packs/not-owned"
export CHOWN_LOG="$TMP/chown.log"
export DOCKER_LOG="$TMP/docker.log"
: >"$CHOWN_LOG"
: >"$DOCKER_LOG"

# shellcheck disable=SC1091
ISPF_ROLLOUT_LIB_ONLY=1 source "$ROOT/deploy/vps-single-rollout.sh"

echo "nested foreign file is chowned to 10001"
FAKE_FOREIGN=1
: >"$CHOWN_LOG"
out="$(ensure_data_dir_owner "$DATA")"
grep -q -- '-R 10001:10001 ' "$CHOWN_LOG"
grep -q 'ui-packs/not-owned' <<<"$out"

echo "tree owned by 10001 is left alone"
FAKE_FOREIGN=0
: >"$CHOWN_LOG"
ensure_data_dir_owner "$DATA"
[[ ! -s "$CHOWN_LOG" ]]

echo "ISPF_SKIP_CHOWN=1 warns and does not chown"
FAKE_FOREIGN=1
: >"$CHOWN_LOG"
ISPF_SKIP_CHOWN=1 ensure_data_dir_owner "$DATA"
[[ ! -s "$CHOWN_LOG" ]]
unset ISPF_SKIP_CHOWN

echo "a nested foreign file still blocks teardown when chown was skipped"
FAKE_FOREIGN=1
if refuse_unowned_data_dir "$DATA"; then
  echo "FAIL: foreign tree was allowed to proceed" >&2
  exit 1
fi
echo "an owned tree may proceed to stop the server"
FAKE_FOREIGN=0
refuse_unowned_data_dir "$DATA"

echo "missing Redis key is set to false"
INSTALL_ROOT="$TMP/install"
redis_listening_on_localhost() { return 1; }
ensure_single_node_redis_opt_in
grep -q '^ISPF_REDIS_ENABLED=false$' "$INSTALL_ROOT/ispf-server.env"

echo "existing Redis key is not rewritten"
printf 'ISPF_REDIS_ENABLED=true\n' >"$INSTALL_ROOT/ispf-server.env"
ensure_single_node_redis_opt_in
grep -q '^ISPF_REDIS_ENABLED=true$' "$INSTALL_ROOT/ispf-server.env"

echo "listening Redis is kept enabled"
rm -f "$INSTALL_ROOT/ispf-server.env"
redis_listening_on_localhost() { return 0; }
out="$(ensure_single_node_redis_opt_in)"
printf '%s\n' "$out"
grep -q 'setting ISPF_REDIS_ENABLED=true' <<<"$out"
grep -q '^ISPF_REDIS_ENABLED=true$' "$INSTALL_ROOT/ispf-server.env"

echo "check-data-dir rejects a nested foreign file before docker"
FAKE_FOREIGN=1
: >"$DOCKER_LOG"
if bash "$ROOT/deploy/tools/check-data-dir.sh" "$DATA"; then
  echo "FAIL: foreign owner was accepted" >&2
  exit 1
fi
[[ ! -s "$DOCKER_LOG" ]]

echo "check-data-dir probes write as uid 10001 with the compose JRE image"
FAKE_FOREIGN=0
: >"$DOCKER_LOG"
ISPF_DATA_DIR_DOCKER="$BIN/docker" bash "$ROOT/deploy/tools/check-data-dir.sh" "$DATA"
grep -q -- '--user 10001:10001' "$DOCKER_LOG"
grep -q 'eclipse-temurin:25-jre-jammy' "$DOCKER_LOG"
grep -q 'touch /d/.w' "$DOCKER_LOG"

echo "check-data-dir fails when the write probe fails"
export DOCKER_FAIL=1
if ISPF_DATA_DIR_DOCKER="$BIN/docker" bash "$ROOT/deploy/tools/check-data-dir.sh" "$DATA"; then
  echo "FAIL: write probe failure was ignored" >&2
  exit 1
fi
unset DOCKER_FAIL

echo "data-dir owner smoke OK"
