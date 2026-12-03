#!/usr/bin/env bash
# Retry ./gradlew for two lookup failures, and stream Gradle output as it
# appears.
#
# HTTP 429 is retried only when it is on a "Could not resolve" / "Could not
# GET" line or on a more-indented cause under that line, up to
# GRADLEW_RETRY_ATTEMPTS (default 4). A test that prints 429 elsewhere is not
# retried.
#
# "Plugin [id: ...] was not found" is retried once, with --info. Gradle prints
# that for a plugin-portal blip and does not include the network cause on the
# first run. If that --info log also has a plugin or dependency resolution
# failure, Gradle's "Failed to get resource ... [HTTP 429/408/5xx]" line
# follows the 429 rule. The same line next to an ordinary test failure does
# not. A typo has no such pair, so it stops after that one extra attempt.
set -euo pipefail

max_attempts="${GRADLEW_RETRY_ATTEMPTS:-4}"
gradlew="${GRADLEW:-./gradlew}"
attempt=1
plugin_retried=0
info_args=()
log=$(mktemp)
trap 'rm -f "$log"' EXIT

# Prints one token: 429, plugin, or none.
classify() {
  awk '
    function indent_of(s,    i) {
      if (match(s, /[^ ]/)) {
        return RSTART - 1
      }
      return length(s)
    }
    function is_resolve(s) {
      return s ~ /Could not resolve / || s ~ /Could not GET /
    }
    function close_outer(ind,    i) {
      while (n >= 1 && ind <= depth[n]) {
        delete depth[n]
        n--
      }
    }
    BEGIN { n = 0; hit429 = 0; plugin_miss = 0; resource_http = 0; resource_in_resolve = 0 }
    {
      if ($0 ~ /Plugin \[id:/ && $0 ~ /was not found/) {
        plugin_miss = 1
      }
      if ($0 ~ /^[[:space:]]*$/) {
        next
      }
      ind = indent_of($0)
      close_outer(ind)
      # Info-level GET failures also happen for a repo Gradle then replaces.
      # Count one only with a plugin miss or inside a resolve block.
      if ($0 ~ /Failed to get resource:/ && $0 ~ /\[HTTP (408|429|5[0-9][0-9])/) {
        resource_http = 1
        if (n >= 1) {
          resource_in_resolve = 1
        }
      }
      if (is_resolve($0)) {
        n++
        depth[n] = ind
        if ($0 ~ /Received status code 429/) {
          hit429 = 1
        }
      } else if ($0 ~ /Received status code 429/ && n >= 1) {
        hit429 = 1
      }
    }
    END {
      if (hit429 || (resource_http && (plugin_miss || resource_in_resolve))) {
        print "429"
      } else if (plugin_miss) {
        print "plugin"
      } else {
        print "none"
      }
    }
  ' "$1"
}

if [ "${1:-}" = "--classify" ]; then
  if [ -z "${2:-}" ] || [ ! -f "$2" ]; then
    echo "usage: $0 --classify LOGFILE" >&2
    exit 2
  fi
  classify "$2"
  exit 0
fi

while true; do
  set +e
  "$gradlew" "$@" "${info_args[@]}" 2>&1 | tee "$log"
  code=${PIPESTATUS[0]}
  set -e
  if [ "$code" -eq 0 ]; then
    exit 0
  fi
  kind=$(classify "$log")
  case "$kind" in
    429)
      if [ "$attempt" -ge "$max_attempts" ]; then
        exit "$code"
      fi
      ;;
    plugin)
      # The opaque "was not found" message is retried once, with --info.
      if [ "$plugin_retried" -ge 1 ]; then
        exit "$code"
      fi
      plugin_retried=1
      info_args=(--info)
      ;;
    *)
      exit "$code"
      ;;
  esac
  echo "::warning::Gradle repository lookup failed (${kind}, attempt ${attempt}); retrying"
  attempt=$((attempt + 1))
  sleep "${GRADLEW_RETRY_SLEEP:-$((attempt * 10))}"
done
