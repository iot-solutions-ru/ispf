#!/usr/bin/env bash
# Retry ./gradlew when a dependency lookup fails with HTTP 429 inside the same
# Gradle resolution block, or when a plugin lookup block itself contains a
# network error. Output is streamed as it is produced. A missing plugin id
# ("was not found in any of the following sources" with no HTTP error) and a
# test that merely prints 429 both fail on the first attempt.
set -euo pipefail

max_attempts="${GRADLEW_RETRY_ATTEMPTS:-4}"
gradlew="${GRADLEW:-./gradlew}"
attempt=1
log=$(mktemp)
trap 'rm -f "$log"' EXIT

# A resolution block is the "Could not resolve" / "Could not GET" line plus
# the more-indented cause lines under it. 429 retries only when it is on that
# line or inside that block. A Plugin [id: failure retries only when the same
# message (through the next Gradle section) contains a network/HTTP error.
retryable() {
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
    function is_http(s) {
      return s ~ /Received status code (408|429|5[0-9][0-9])/ \
        || s ~ /Connection reset/ \
        || s ~ /Connection refused/ \
        || s ~ /connect timed out/ \
        || s ~ /Read timed out/ \
        || s ~ /UnknownHostException/ \
        || s ~ /No route to host/ \
        || s ~ /Temporary failure in name resolution/
    }
    function close_outer(ind,    i) {
      while (n >= 1 && ind <= depth[n]) {
        delete depth[n]
        n--
      }
    }
    BEGIN { n = 0; plugin = 0; hit = 0 }
    {
      if (plugin && ($0 ~ /^(\* |FAILURE:|BUILD )/ \
          || ($0 !~ /^[[:space:]]*$/ && $0 !~ /Plugin \[id:/ \
              && indent_of($0) == 0 && $0 !~ /^- /))) {
        plugin = 0
      }
      if ($0 ~ /Plugin \[id:/) {
        plugin = 1
        if (is_http($0)) {
          hit = 1
        }
      } else if (plugin && is_http($0)) {
        hit = 1
      }

      if ($0 ~ /^[[:space:]]*$/) {
        next
      }
      ind = indent_of($0)
      close_outer(ind)
      if (is_resolve($0)) {
        n++
        depth[n] = ind
        if ($0 ~ /Received status code 429/) {
          hit = 1
        }
      } else if ($0 ~ /Received status code 429/ && n >= 1) {
        hit = 1
      }
    }
    END { exit hit ? 0 : 1 }
  ' "$log"
}

while true; do
  set +e
  "$gradlew" "$@" 2>&1 | tee "$log"
  code=${PIPESTATUS[0]}
  set -e
  if [ "$code" -eq 0 ]; then
    exit 0
  fi
  if [ "$attempt" -ge "$max_attempts" ]; then
    exit "$code"
  fi
  if ! retryable; then
    exit "$code"
  fi
  echo "::warning::Gradle repository lookup failed (attempt ${attempt}/${max_attempts}); retrying"
  attempt=$((attempt + 1))
  sleep "${GRADLEW_RETRY_SLEEP:-$((attempt * 10))}"
done
