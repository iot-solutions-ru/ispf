#!/usr/bin/env bash
# Retry ./gradlew when plugin-portal or Maven Central lookup fails before the
# build really starts. Gradle output is streamed as it is produced. A test
# failure is not retried, including one whose log merely contains "429".
set -euo pipefail

max_attempts="${GRADLEW_RETRY_ATTEMPTS:-4}"
gradlew="${GRADLEW:-./gradlew}"
attempt=1
log=$(mktemp)
trap 'rm -f "$log"' EXIT

# Plugin portal blips are reported as "Plugin [id:" / "could not resolve plugin
# artifact". A Maven Central 429 counts only next to Gradle's own resolution
# lines (Could not resolve / Could not GET), not a 429 printed by a test.
retryable() {
  if grep -Eq 'Plugin \[id:|could not resolve plugin artifact' "$log"; then
    return 0
  fi
  if grep -Eq 'Could not (resolve|GET)' "$log" \
    && grep -Eq 'Received status code 429' "$log"; then
    return 0
  fi
  return 1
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
