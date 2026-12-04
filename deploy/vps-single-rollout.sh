#!/usr/bin/env bash
# Jar + UI rollout on VPS single-node (docker-compose.vps-single.yml).
# Also migrates from multi-replica cluster leftovers to the unified stack.
set -euo pipefail

STAGING="${1:-}"
INSTALL_ROOT="${ISPF_INSTALL_ROOT:-/opt/ispf}"
COMPOSE_FILE="${INSTALL_ROOT}/docker-compose.vps-single.yml"
BASE="http://127.0.0.1:8080"
DATA_DIR_UID=10001
DATA_DIR_GID=10001

log() { echo "==> $*"; }

upsert_env() {
  local key="$1" value="$2"
  touch "$INSTALL_ROOT/ispf-server.env"
  chmod 600 "$INSTALL_ROOT/ispf-server.env"
  if grep -q "^${key}=" "$INSTALL_ROOT/ispf-server.env" 2>/dev/null; then
    sed -i "s|^${key}=.*|${key}=${value}|" "$INSTALL_ROOT/ispf-server.env"
  else
    echo "${key}=${value}" >> "$INSTALL_ROOT/ispf-server.env"
  fi
}

remove_env_key() {
  local key="$1"
  if [[ -f "$INSTALL_ROOT/ispf-server.env" ]]; then
    sed -i "/^${key}=/d" "$INSTALL_ROOT/ispf-server.env"
  fi
}

remove_matching_containers() {
  # Under set -o pipefail, bare `docker ps | grep` exits 1 when nothing matches and
  # aborts the whole rollout after jar/UI install. Always tolerate empty matches.
  local pattern="$1"
  local names
  names="$(docker ps -a --format '{{.Names}}' 2>/dev/null | grep -E "$pattern" || true)"
  if [[ -z "$names" ]]; then
    return 0
  fi
  while IFS= read -r c; do
    [[ -n "$c" ]] || continue
    docker rm -f "$c" 2>/dev/null || true
  done <<< "$names"
}

# First path under data_dir that is not uid 10001, or the directory itself when
# it is missing. Empty output means the whole tree is owned by 10001.
data_dir_foreign_path() {
  local data_dir="$1"
  if [[ ! -d "$data_dir" ]]; then
    printf '%s\n' "$data_dir"
    return 0
  fi
  find "$data_dir" ! -uid "$DATA_DIR_UID" -print -quit
}

# Host data dir must be writable by the container user (uid 10001), including
# nested trees such as ui-packs and drivers. Idempotent when every entry is
# already uid 10001. ISPF_SKIP_CHOWN=1 only warns; it does not allow the
# rollout to stop the running server (see refuse_unowned_data_dir).
ensure_data_dir_owner() {
  local data_dir="$1"
  if [[ -z "$data_dir" ]]; then
    echo "ERROR: ensure_data_dir_owner: data dir path is required" >&2
    return 1
  fi
  if [[ ! -e "$data_dir" ]]; then
    if [[ "${ISPF_SKIP_CHOWN:-}" == "1" ]]; then
      log "WARN: $data_dir does not exist and ISPF_SKIP_CHOWN=1, not creating it"
      return 0
    fi
    mkdir -p "$data_dir"
  fi
  if [[ ! -d "$data_dir" ]]; then
    echo "ERROR: $data_dir exists and is not a directory" >&2
    return 1
  fi
  local foreign
  foreign="$(data_dir_foreign_path "$data_dir")"
  if [[ -z "$foreign" ]]; then
    log "data dir $data_dir is owned by uid $DATA_DIR_UID (no other uid inside)"
    return 0
  fi
  if [[ "${ISPF_SKIP_CHOWN:-}" == "1" ]]; then
    log "WARN: $foreign is not uid $DATA_DIR_UID. ISPF_SKIP_CHOWN=1, not running chown. The container runs as uid $DATA_DIR_UID and will fail with AccessDeniedException or Permission denied on /opt/ispf/data until: sudo chown -R ${DATA_DIR_UID}:${DATA_DIR_GID} $data_dir"
    return 0
  fi
  log "chown -R ${DATA_DIR_UID}:${DATA_DIR_GID} $data_dir (found $foreign)"
  chown -R "${DATA_DIR_UID}:${DATA_DIR_GID}" "$data_dir"
}

# Hard stop before the running server is taken down. ISPF_SKIP_CHOWN and
# ISPF_SKIP_DATA_DIR_CHECK do not apply: a root-owned file left by tar must
# not be followed by removing the current container.
refuse_unowned_data_dir() {
  local data_dir="$1"
  local foreign
  foreign="$(data_dir_foreign_path "$data_dir")"
  if [[ -n "$foreign" ]]; then
    echo "ERROR: $foreign is not uid ${DATA_DIR_UID}. Not stopping the running server." >&2
    echo "Fix: sudo chown -R ${DATA_DIR_UID}:${DATA_DIR_GID} $data_dir" >&2
    return 1
  fi
}

redis_listening_on_localhost() {
  # Short connect. A filtered port must not stall the rollout.
  timeout 2 bash -c 'echo >/dev/tcp/127.0.0.1/6379' >/dev/null 2>&1
}

# Single-node compose no longer forces Redis. An existing env key is left alone.
# When the key is absent: a Redis already listening on 127.0.0.1:6379 keeps
# working (write true); otherwise write false so a missing Redis cannot turn
# /actuator/health DOWN.
ensure_single_node_redis_opt_in() {
  local env_file="$INSTALL_ROOT/ispf-server.env"
  if [[ -f "$env_file" ]] && grep -q '^ISPF_REDIS_ENABLED=' "$env_file"; then
    log "ISPF_REDIS_ENABLED already set in $env_file"
    return 0
  fi
  if redis_listening_on_localhost; then
    log "Redis listens on 127.0.0.1:6379 and ISPF_REDIS_ENABLED is unset; setting ISPF_REDIS_ENABLED=true so this host keeps Redis"
    upsert_env ISPF_REDIS_ENABLED true
    return 0
  fi
  log "No ISPF_REDIS_ENABLED and no Redis on 127.0.0.1:6379; setting ISPF_REDIS_ENABLED=false"
  upsert_env ISPF_REDIS_ENABLED false
}

run_data_dir_check() {
  local data_dir="$1"
  if [[ "${ISPF_SKIP_DATA_DIR_CHECK:-}" == "1" ]]; then
    log "WARN: ISPF_SKIP_DATA_DIR_CHECK=1 — not probing writability of $data_dir"
    return 0
  fi
  local rollout_dir candidate
  rollout_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
  for candidate in \
    "$rollout_dir/tools/check-data-dir.sh" \
    "$rollout_dir/check-data-dir.sh" \
    "${INSTALL_ROOT}/bin/check-data-dir.sh"
  do
    if [[ -f "$candidate" ]]; then
      bash "$candidate" "$data_dir"
      return 0
    fi
  done
  log "WARN: check-data-dir.sh was not found next to this script or in ${INSTALL_ROOT}/bin; write probe skipped"
}

# Tests source this file with ISPF_ROLLOUT_LIB_ONLY=1 and stop before Docker.
# `return` is valid when sourced; a direct run with the flag exits 0.
if [[ "${ISPF_ROLLOUT_LIB_ONLY:-}" == "1" ]]; then
  # shellcheck disable=SC2317
  return 0 2>/dev/null || exit 0
fi

# Preflight before any install, web-console wipe, or container removal.
# A failed check leaves the running server in place.
log "Data directory owner (container uid ${DATA_DIR_UID}) before install"
ensure_data_dir_owner "$INSTALL_ROOT/data"
run_data_dir_check "$INSTALL_ROOT/data"

# Prefer Compose V2 plugin when it actually accepts -f; else legacy docker-compose.
if docker compose -f "$COMPOSE_FILE" config >/dev/null 2>&1; then
  COMPOSE=(docker compose -f "$COMPOSE_FILE")
elif command -v docker-compose >/dev/null 2>&1; then
  COMPOSE=(docker-compose -f "$COMPOSE_FILE")
else
  echo "ERROR: docker compose required" >&2
  exit 1
fi

if [[ -n "$STAGING" && -d "$STAGING" ]]; then
  if [[ ! -f "$STAGING/ispf-server.jar" || ! -f "$STAGING/web-console.zip" ]]; then
    echo "Missing staging artifacts in $STAGING" >&2
    exit 1
  fi
  log "Install jar + UI from $STAGING"
  install -m 644 "$STAGING/ispf-server.jar" "$INSTALL_ROOT/ispf-server.jar"
  TMP=$(mktemp -d)
  unzip -oq "$STAGING/web-console.zip" -d "$TMP"
  install -d -m 755 "$INSTALL_ROOT/web-console"
  rm -rf "$INSTALL_ROOT/web-console"/*
  if [[ -d "$TMP/dist" ]]; then
    cp -a "$TMP/dist"/. "$INSTALL_ROOT/web-console/"
  else
    cp -a "$TMP"/. "$INSTALL_ROOT/web-console/"
  fi
  rm -rf "$TMP"
  chmod -R a+rX "$INSTALL_ROOT/web-console"
  if [[ -f "$STAGING/driver-packs.tar.gz" ]]; then
    install -d "$INSTALL_ROOT/data/drivers"
    tar -xzf "$STAGING/driver-packs.tar.gz" -C "$INSTALL_ROOT/data/drivers"
    # tar runs as root. Fix ownership now; the gate below probes again
    # before the running server is stopped.
    ensure_data_dir_owner "$INSTALL_ROOT/data"
  fi
  if [[ -n "${STAGING##*/}" ]]; then
    echo "${STAGING##*/}" > "$INSTALL_ROOT/current-release.txt" || true
  fi
  REPAIR="$INSTALL_ROOT/bin/vps-flyway-repair.sh"
  if [[ -x "$REPAIR" ]]; then
    log "Flyway repair"
    "$REPAIR" "$INSTALL_ROOT/ispf-server.jar" || true
  fi
fi

# Unpack of driver packs (and a skipped chown) can leave uid 0 files after
# the first probe. Re-check before systemd stop and container removal.
log "Data directory owner before stopping the running server"
ensure_data_dir_owner "$INSTALL_ROOT/data"
refuse_unowned_data_dir "$INSTALL_ROOT/data"
run_data_dir_check "$INSTALL_ROOT/data"

log "Stop systemd fallback"
systemctl stop ispf-server 2>/dev/null || true
systemctl disable ispf-server 2>/dev/null || true

log "Configure single unified env"
upsert_env ISPF_CLUSTER_ENABLED false
upsert_env ISPF_REPLICA_ROLE all
upsert_env ISPF_BOOTSTRAP_FIXTURES_ENABLED false
upsert_env ISPF_PLATFORM_METRICS_PROBE_ENABLED false
remove_env_key ISPF_REPLICA_PROFILE
ensure_single_node_redis_opt_in

log "Remove stale cluster instances (if any)"
remove_matching_containers 'ispf-vps-replica|ispf-vps-nginx|ispf-vps-worker|ispf-nats|_ispf-vps-|_ispf-nats'

PRUNE="$INSTALL_ROOT/bin/vps-cluster-prune-stale.sh"
if [[ -x "$PRUNE" ]]; then
  log "Prune stale cluster registry rows"
  "$PRUNE" || true
fi

log "Start single unified stack (replica-1 + nginx)"
"${COMPOSE[@]}" up -d ispf-server-1 nginx

log "Wait for unified node"
for i in $(seq 1 90); do
  INFO=$(curl -sf --no-keepalive -H "Connection: close" "${BASE}/api/v1/info" 2>/dev/null || true)
  RID=$(echo "$INFO" | python3 -c "import json,sys; print(json.load(sys.stdin).get('replicaId',''))" 2>/dev/null || true)
  CLUSTER=$(echo "$INFO" | python3 -c "import json,sys; print(json.load(sys.stdin).get('clusterEnabled', True))" 2>/dev/null || true)
  ROLE=$(echo "$INFO" | python3 -c "import json,sys; print(json.load(sys.stdin).get('replicaRole',''))" 2>/dev/null || true)
  if [[ "$RID" == "replica-1" && "$CLUSTER" == "False" && "$ROLE" == "all" ]]; then
    log "Unified node ready: $RID role=$ROLE cluster=$CLUSTER"
    break
  fi
  if [[ "$i" -eq 90 ]]; then
    echo "ERROR: unified node not ready (rid=$RID cluster=$CLUSTER role=$ROLE)" >&2
    docker ps
    docker logs ispf-vps-replica-1 2>&1 | tail -40
    exit 1
  fi
  sleep 3
done

curl -sf "${BASE}/api/v1/info" | python3 -m json.tool | head -16
curl -sf -o /dev/null -w "HTTPS root: %{http_code}\n" https://ispf.iot-solutions.ru/ || true
docker ps --format 'table {{.Names}}\t{{.Status}}' | grep -E 'ispf-vps|ispf-nats' || true
log "Single unified rollout complete"
