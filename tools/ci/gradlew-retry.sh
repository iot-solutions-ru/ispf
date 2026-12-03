#!/usr/bin/env bash
# Retry ./gradlew when plugin-portal or Maven Central lookup fails before the
# build really starts. The kotlin-dsl marker is only on plugins.gradle.org, and
# Gradle reports a portal blip as "could not resolve plugin artifact". A test
# failure does not match and is not retried.
set -euo pipefail

max_attempts="${GRADLEW_RETRY_ATTEMPTS:-4}"
gradlew="${GRADLEW:-./gradlew}"
attempt=1
log=$(mktemp)
trap 'rm -f "$log"' EXIT

while true; do
  set +e
  "$gradlew" "$@" >"$log" 2>&1
  code=$?
  set -e
  cat "$log"
  if [ "$code" -eq 0 ]; then
    exit 0
  fi
  if [ "$attempt" -ge "$max_attempts" ]; then
    exit "$code"
  fi
  if ! grep -Eq 'could not resolve plugin artifact|Received status code 429' "$log"; then
    exit "$code"
  fi
  echo "::warning::Gradle repository lookup failed (attempt ${attempt}/${max_attempts}); retrying"
  attempt=$((attempt + 1))
  sleep "${GRADLEW_RETRY_SLEEP:-$((attempt * 10))}"
done
