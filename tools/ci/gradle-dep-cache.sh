#!/usr/bin/env bash
# Pack or unpack the Gradle dependency cache for a later job in the same run.
# This archive is not the branch cache. setup-gradle writes that only on main.
set -euo pipefail

usage() {
  echo "usage: gradle-dep-cache.sh pack|unpack ARCHIVE" >&2
  exit 2
}

mode="${1:-}"
archive="${2:-}"
if [ -z "$mode" ] || [ -z "$archive" ]; then
  usage
fi
home="${GRADLE_USER_HOME:-$HOME/.gradle}"

case "$mode" in
  pack)
    if [ ! -d "$home/caches/modules-2" ]; then
      echo "gradle-dep-cache: no $home/caches/modules-2" >&2
      exit 1
    fi
    mkdir -p "$(dirname "$archive")"
    list=$(mktemp)
    trap 'rm -f "$list"' EXIT
    {
      echo caches/modules-2
      if [ -d "$home/wrapper" ]; then
        echo wrapper
      fi
      if [ -d "$home/caches" ]; then
        find "$home/caches" -mindepth 2 -maxdepth 2 -type d \
          \( -name generated-gradle-jars -o -name kotlin-dsl -o -name scripts \) |
          while IFS= read -r dir; do
            printf '%s\n' "${dir#"$home"/}"
          done
      fi
    } > "$list"
    tar -C "$home" -czf "$archive" --exclude='*.lock' -T "$list"
    ls -lh "$archive"
    ;;
  unpack)
    if [ ! -f "$archive" ]; then
      echo "gradle-dep-cache: no archive at $archive; Gradle will use the restored user home only."
      exit 0
    fi
    mkdir -p "$home"
    tar -C "$home" -xzf "$archive"
    ;;
  *)
    usage
    ;;
esac
