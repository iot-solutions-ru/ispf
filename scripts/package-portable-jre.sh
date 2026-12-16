#!/usr/bin/env bash
# Build ispf-*-portable-jre.zip: existing portable layout + jlink JRE 25 + hardened launcher.
# Does NOT replace ispf-*-portable.zip (host JDK still required there).
#
# Usage (from repo root, after a portable JAR exists):
#   ./scripts/package-portable-jre.sh [--version 0.0.0] [--jar path/to/ispf-server.jar] [--out-dir .]
#
# JDK for jlink: ISPF_JLINK_JAVA_HOME, else JAVA_HOME if it is 25+, else Foojay cache under ~/.gradle/jdks.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VERSION=""
JAR=""
OUT_DIR="$ROOT"
OS_NAME="$(uname -s | tr '[:upper:]' '[:lower:]')"
ARCH="$(uname -m)"
case "$ARCH" in
  x86_64|amd64) ARCH_LABEL="x64" ;;
  aarch64|arm64) ARCH_LABEL="aarch64" ;;
  *) ARCH_LABEL="$ARCH" ;;
esac

while [[ $# -gt 0 ]]; do
  case "$1" in
    --version) VERSION="$2"; shift 2 ;;
    --jar) JAR="$2"; shift 2 ;;
    --out-dir) OUT_DIR="$2"; shift 2 ;;
    -h|--help)
      sed -n '2,12p' "$0"
      exit 0
      ;;
    *) echo "Unknown arg: $1" >&2; exit 2 ;;
  esac
done

if [[ -z "$VERSION" ]]; then
  if [[ -f "$ROOT/gradle.properties" ]]; then
    VERSION="$(grep -E '^version\s*=' "$ROOT/gradle.properties" | head -1 | cut -d= -f2 | tr -d '[:space:]' || true)"
  fi
  VERSION="${VERSION:-0.0.0-SNAPSHOT}"
fi

if [[ -z "$JAR" ]]; then
  for candidate in \
    "$ROOT/ispf-server.jar" \
    "$ROOT/packages/ispf-server/build/libs/ispf-server-"*".jar"
  do
    # shellcheck disable=SC2086
    if compgen -G "$candidate" > /dev/null; then
      JAR="$(ls -1 $candidate | head -1)"
      break
    fi
  done
fi
if [[ -z "${JAR}" || ! -f "$JAR" ]]; then
  echo "ispf-server.jar not found. Build with -PembedWebConsole=true first, or pass --jar." >&2
  exit 1
fi

resolve_jlink_home() {
  if [[ -n "${ISPF_JLINK_JAVA_HOME:-}" && -x "${ISPF_JLINK_JAVA_HOME}/bin/jlink" ]]; then
    echo "$ISPF_JLINK_JAVA_HOME"
    return
  fi
  if [[ -n "${JAVA_HOME:-}" && -x "${JAVA_HOME}/bin/jlink" ]]; then
    ver="$("$JAVA_HOME/bin/java" -version 2>&1 | head -1 || true)"
    if echo "$ver" | grep -Eq 'version "25'; then
      echo "$JAVA_HOME"
      return
    fi
  fi
  # Foojay / Gradle toolchain cache (Temurin 25)
  local found
  found="$(find "${HOME}/.gradle/jdks" -path '*/bin/jlink' 2>/dev/null | head -1 || true)"
  if [[ -n "$found" ]]; then
    dirname "$(dirname "$found")"
    return
  fi
  return 1
}

if ! JLINK_HOME="$(resolve_jlink_home)"; then
  echo "No JDK 25 with jlink found. Set ISPF_JLINK_JAVA_HOME or install Temurin 25." >&2
  echo "This environment may be network-limited for OpenJDK downloads." >&2
  exit 1
fi

JLINK="$JLINK_HOME/bin/jlink"
echo "Using jlink from $JLINK_HOME"

PORTABLE_DIR="$OUT_DIR/ispf-${VERSION}-jre"
rm -rf "$PORTABLE_DIR"
mkdir -p "$PORTABLE_DIR"
cp "$JAR" "$PORTABLE_DIR/ispf-server.jar"
cp "$ROOT/scripts/start-jre.sh" "$ROOT/scripts/start-jre.bat" "$PORTABLE_DIR/"
chmod +x "$PORTABLE_DIR/start-jre.sh"
# Keep classic launchers for operators who prefer host JDK + local profile.
cp "$ROOT/scripts/start.sh" "$ROOT/scripts/start.bat" "$PORTABLE_DIR/"
chmod +x "$PORTABLE_DIR/start.sh"

if [[ -d "$ROOT/drivers" ]]; then
  cp -a "$ROOT/drivers" "$PORTABLE_DIR/drivers"
elif [[ -d "$ROOT/build/driver-packs" ]]; then
  mkdir -p "$PORTABLE_DIR/drivers"
  cp -a "$ROOT/build/driver-packs/." "$PORTABLE_DIR/drivers/"
fi

echo "Running jlink (java.base + desktop + management + naming + xml + security + zipfs)…"
"$JLINK" \
  --add-modules java.base,java.desktop,java.logging,java.management,java.naming,java.net.http,java.prefs,java.rmi,java.scripting,java.security.jgss,java.security.sasl,java.sql,java.sql.rowset,java.transaction.xa,java.xml,java.xml.crypto,jdk.crypto.ec,jdk.crypto.cryptoki,jdk.httpserver,jdk.jdwp.agent,jdk.jfr,jdk.management,jdk.unsupported,jdk.zipfs \
  --strip-debug \
  --no-man-pages \
  --no-header-files \
  --compress=2 \
  --output "$PORTABLE_DIR/jre"

{
  echo "ISPF portable with bundled JRE 25 (Windows / Linux)"
  echo ""
  echo "Artifact: ispf-${VERSION}-portable-jre.zip"
  echo "Host JDK is NOT required. Classic ispf-*-portable.zip still needs JDK 25 on PATH."
  echo ""
  echo "Linux:   chmod +x start-jre.sh && ./start-jre.sh"
  echo "Windows: start-jre.bat"
  echo ""
  echo "Profile: local,portable-hardened — embedded H2, NO default admin/admin."
  echo "First run:"
  echo "  1. Open http://localhost:8080"
  echo "  2. GET /api/v1/auth/config → setupRequired=true"
  echo "  3. POST /api/v1/auth/setup {\"username\":\"admin\",\"password\":\"<≥8 chars>\"}"
  echo "  4. Sign in with that password"
  echo ""
  echo "sim_run jobs: PlatformJobWorkerScheduler discovers PlatformJobExecutor beans;"
  echo "  SimRunJobExecutor supports job type sim_run under this profile (same as local)."
  echo "  Verify: after setup, POST /api/v1/sim/experiments with a modelPath and poll the run;"
  echo "  or check platform_jobs for type=sim_run while an async experiment runs."
  echo ""
  echo "RED OS (РЕД ОС): listed as a target for this single-PC zip. This packaging path"
  echo "  was NOT tested on RED OS in the agent/CI environment that built it — validate"
  echo "  on a RED OS host before production use (glibc, filesystem, and desktop launch)."
  echo ""
  echo "jlink home used at build: $JLINK_HOME"
  echo "OS/arch of this build: ${OS_NAME}/${ARCH_LABEL}"
  echo "Cross-OS note: ship a Linux jlink tree for Linux hosts and a Windows jlink tree"
  echo "  for Windows hosts (jlink output is not portable across OS families)."
} > "$PORTABLE_DIR/README.txt"

ZIP_NAME="ispf-${VERSION}-portable-jre.zip"
(
  cd "$OUT_DIR"
  rm -f "$ZIP_NAME"
  zip -r "$ZIP_NAME" "ispf-${VERSION}-jre"
)
echo "Wrote $OUT_DIR/$ZIP_NAME"
