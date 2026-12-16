#!/usr/bin/env bash
# ISPF launcher using a bundled jlink JRE 25 next to this script (portable-jre zip).
# Profile: local,portable-hardened — embedded H2, no default admin/admin.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

if [[ $# -ge 1 ]]; then
  JAR="$1"
elif [[ -f ispf-server.jar ]]; then
  JAR="ispf-server.jar"
elif [[ -f ../ispf-server.jar ]]; then
  JAR="../ispf-server.jar"
else
  echo "Missing ispf-server.jar" >&2
  exit 1
fi

JAVA_BIN=""
if [[ -x "$SCRIPT_DIR/jre/bin/java" ]]; then
  JAVA_BIN="$SCRIPT_DIR/jre/bin/java"
elif [[ -x "$SCRIPT_DIR/jre/bin/java.exe" ]]; then
  JAVA_BIN="$SCRIPT_DIR/jre/bin/java.exe"
else
  echo "Bundled JRE not found at $SCRIPT_DIR/jre. Use start.sh with a host JDK 25, or rebuild with scripts/package-portable-jre.sh." >&2
  exit 1
fi

export ISPF_DATA_DIR="${ISPF_DATA_DIR:-./data}"
mkdir -p "$ISPF_DATA_DIR"

if [[ -z "${ISPF_DRIVER_PACKS_DIR:-}" ]]; then
  if [[ -d "$SCRIPT_DIR/drivers" ]]; then
    export ISPF_DRIVER_PACKS_DIR="$SCRIPT_DIR/drivers"
  else
    JAR_DIR="$(cd "$(dirname "$JAR")" && pwd)"
    if [[ -d "$JAR_DIR/drivers" ]]; then
      export ISPF_DRIVER_PACKS_DIR="$JAR_DIR/drivers"
    fi
  fi
fi

echo "Starting ISPF (local + portable-hardened, bundled JRE)"
echo "  UI:       http://localhost:8080"
echo "  Login:    first-run setup required (no default admin/admin)"
echo "            GET /api/v1/auth/config → setupRequired"
echo "            POST /api/v1/auth/setup {\"username\":\"admin\",\"password\":\"…\"}"
echo "  Database: embedded H2 — ${SCRIPT_DIR}/data/ispf-local.mv.db"
if [[ -n "${ISPF_DRIVER_PACKS_DIR:-}" ]]; then
  echo "  Drivers:  ${ISPF_DRIVER_PACKS_DIR}"
fi
echo
exec "$JAVA_BIN" -jar "$JAR" --spring.profiles.active=local,portable-hardened
