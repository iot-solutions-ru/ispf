#!/usr/bin/env bash
# Temp-dir smoke for ensure_data_dir_owner and check-data-dir.sh (no root, no Docker).
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

BIN="$TMP/bin"
DATA="$TMP/data"
mkdir -p "$BIN" "$DATA" "$TMP/install"

cat >"$BIN/stat" <<'EOF'
#!/bin/sh
echo "${FAKE_UID:?FAKE_UID is required}"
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
chmod +x "$BIN/stat" "$BIN/chown" "$BIN/docker"

export PATH="$BIN:$PATH"
export FAKE_UID=0
export CHOWN_LOG="$TMP/chown.log"
export DOCKER_LOG="$TMP/docker.log"
: >"$CHOWN_LOG"
: >"$DOCKER_LOG"

# shellcheck disable=SC1091
ISPF_ROLLOUT_LIB_ONLY=1 source "$ROOT/deploy/vps-single-rollout.sh"

echo "wrong owner is chowned to 10001"
FAKE_UID=0
: >"$CHOWN_LOG"
ensure_data_dir_owner "$DATA"
grep -q -- '-R 10001:10001 ' "$CHOWN_LOG"

echo "correct owner is left alone"
FAKE_UID=10001
: >"$CHOWN_LOG"
ensure_data_dir_owner "$DATA"
[[ ! -s "$CHOWN_LOG" ]]

echo "ISPF_SKIP_CHOWN=1 warns and does not chown"
FAKE_UID=0
: >"$CHOWN_LOG"
ISPF_SKIP_CHOWN=1 ensure_data_dir_owner "$DATA"
[[ ! -s "$CHOWN_LOG" ]]
unset ISPF_SKIP_CHOWN

echo "missing Redis key is set to false"
INSTALL_ROOT="$TMP/install"
redis_listening_on_localhost() { return 1; }
ensure_single_node_redis_opt_in
grep -q '^ISPF_REDIS_ENABLED=false$' "$INSTALL_ROOT/ispf-server.env"

echo "existing Redis key is not rewritten"
printf 'ISPF_REDIS_ENABLED=true\n' >"$INSTALL_ROOT/ispf-server.env"
ensure_single_node_redis_opt_in
grep -q '^ISPF_REDIS_ENABLED=true$' "$INSTALL_ROOT/ispf-server.env"

echo "listening Redis does not invent a false flag"
rm -f "$INSTALL_ROOT/ispf-server.env"
redis_listening_on_localhost() { return 0; }
ensure_single_node_redis_opt_in
if [[ -f "$INSTALL_ROOT/ispf-server.env" ]] && grep -q '^ISPF_REDIS_ENABLED=' "$INSTALL_ROOT/ispf-server.env"; then
  echo "FAIL: Redis key was written while the port was open" >&2
  exit 1
fi

echo "check-data-dir rejects a foreign owner before docker"
FAKE_UID=0
: >"$DOCKER_LOG"
if bash "$ROOT/deploy/tools/check-data-dir.sh" "$DATA"; then
  echo "FAIL: foreign owner was accepted" >&2
  exit 1
fi
[[ ! -s "$DOCKER_LOG" ]]

echo "check-data-dir probes write as uid 10001"
FAKE_UID=10001
: >"$DOCKER_LOG"
ISPF_DATA_DIR_DOCKER="$BIN/docker" bash "$ROOT/deploy/tools/check-data-dir.sh" "$DATA"
grep -q -- '--user 10001:10001' "$DOCKER_LOG"
grep -q 'touch /d/.w' "$DOCKER_LOG"

echo "check-data-dir fails when the write probe fails"
export DOCKER_FAIL=1
if ISPF_DATA_DIR_DOCKER="$BIN/docker" bash "$ROOT/deploy/tools/check-data-dir.sh" "$DATA"; then
  echo "FAIL: write probe failure was ignored" >&2
  exit 1
fi
unset DOCKER_FAIL

echo "data-dir owner smoke OK"
