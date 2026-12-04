#!/usr/bin/env bash
# Confirm the ISPF data directory is owned by uid 10001 and writable by that user.
# The JVM containers in docker-compose.vps-*.yml run as 10001:10001.
set -euo pipefail

DATA_DIR="${1:-${ISPF_DATA_DIR:-${ISPF_INSTALL_ROOT:-/opt/ispf}/data}}"
EXPECTED_UID="${ISPF_DATA_UID:-10001}"
EXPECTED_GID="${ISPF_DATA_GID:-10001}"
DOCKER="${ISPF_DATA_DIR_DOCKER:-docker}"
# Same image the single-node compose already runs. Do not pull a second image.
PROBE_IMAGE="${ISPF_DATA_DIR_PROBE_IMAGE:-eclipse-temurin:25-jre-jammy}"

if [[ ! -d "$DATA_DIR" ]]; then
  echo "ERROR: data directory does not exist: $DATA_DIR" >&2
  exit 1
fi

foreign="$(find "$DATA_DIR" ! -uid "$EXPECTED_UID" -print -quit)"
if [[ -n "$foreign" ]]; then
  echo "ERROR: $foreign is not owned by uid $EXPECTED_UID." >&2
  echo "The container runs as uid $EXPECTED_UID and fails with AccessDeniedException or Permission denied on /opt/ispf/data (including ui-packs and drivers)." >&2
  echo "Fix: sudo chown -R ${EXPECTED_UID}:${EXPECTED_GID} $DATA_DIR" >&2
  exit 1
fi

# Probe write as the container user, then remove the marker.
if ! "$DOCKER" run --rm --user "${EXPECTED_UID}:${EXPECTED_GID}" -v "${DATA_DIR}:/d" "$PROBE_IMAGE" sh -c 'touch /d/.w && rm -f /d/.w'; then
  echo "ERROR: uid ${EXPECTED_UID} cannot write $DATA_DIR (docker run --user ${EXPECTED_UID}:${EXPECTED_GID} ${PROBE_IMAGE} touch /d/.w failed)." >&2
  exit 1
fi

echo "==> data dir OK: $DATA_DIR uid=$EXPECTED_UID writable by ${EXPECTED_UID}:${EXPECTED_GID}"
