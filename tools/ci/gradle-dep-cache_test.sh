#!/usr/bin/env bash
# Pack/unpack round trip, and the warm module list matches Driver interop.
set -euo pipefail

root=$(cd "$(dirname "$0")/../.." && pwd)
pack="$root/tools/ci/gradle-dep-cache.sh"
warm="$root/tools/ci/warm-gradle-cache.sh"
workflow="$root/.github/workflows/driver-interop.yml"

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

src="$tmp/src-home"
dst="$tmp/dst-home"
mkdir -p "$src/caches/modules-2/files-2.1" "$src/caches/9.9.4/kotlin-dsl" "$src/wrapper/dists/gradle"
echo "pom" > "$src/caches/modules-2/files-2.1/example.pom"
echo "locked" > "$src/caches/modules-2/modules-2.lock"
echo "scripts" > "$src/caches/9.9.4/kotlin-dsl/marker.txt"
echo "dist" > "$src/wrapper/dists/gradle/gradle.zip"
mkdir -p "$src/caches/transforms-3"
echo "skip" > "$src/caches/transforms-3/transformed.jar"

archive="$tmp/cache.tgz"
GRADLE_USER_HOME="$src" bash "$pack" pack "$archive"
GRADLE_USER_HOME="$dst" bash "$pack" unpack "$archive"

test -f "$dst/caches/modules-2/files-2.1/example.pom"
test -f "$dst/caches/9.9.4/kotlin-dsl/marker.txt"
test -f "$dst/wrapper/dists/gradle/gradle.zip"
if [ -e "$dst/caches/modules-2/modules-2.lock" ]; then
  echo "lock file was packed" >&2
  exit 1
fi
if [ -e "$dst/caches/transforms-3/transformed.jar" ]; then
  echo "transforms were packed" >&2
  exit 1
fi

# Missing archive is not a failure: the caller still has the branch cache.
GRADLE_USER_HOME="$dst" bash "$pack" unpack "$tmp/missing.tgz"

python3 - "$workflow" "$warm" <<'PY'
import pathlib, re, sys

workflow = pathlib.Path(sys.argv[1]).read_text(encoding="utf-8")
warm = pathlib.Path(sys.argv[2]).read_text(encoding="utf-8")

def array(name: str) -> list[str]:
    match = re.search(rf"{name}=\(\n((?:  ispf-\S+\n)+)\)", warm)
    if not match:
        raise SystemExit(f"missing {name} in warm-gradle-cache.sh")
    return [line.strip() for line in match.group(1).splitlines() if line.strip()]

matrix = array("MATRIX_MODULES")
listed = []
in_matrix = False
for line in workflow.splitlines():
    if re.match(r"\s+module:\s*$", line):
        in_matrix = True
        continue
    if in_matrix:
        item = re.match(r"\s+- (ispf-\S+)\s*$", line)
        if item:
            listed.append(item.group(1))
            continue
        if line.strip():
            break

if listed != matrix:
    raise SystemExit(
        "Driver interop matrix and MATRIX_MODULES differ:\n"
        f"  workflow: {listed}\n"
        f"  warm:     {matrix}"
    )
if "ispf-driver-stub-kit" not in array("GATE_MODULES") or "ispf-server" not in array("GATE_MODULES"):
    raise SystemExit("GATE_MODULES must include stub-kit and ispf-server")
print(f"gradle-dep-cache ok ({len(matrix)} matrix modules)")
PY
