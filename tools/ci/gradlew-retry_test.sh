#!/usr/bin/env bash
# Classifier fixtures for tools/ci/gradlew-retry.sh. No Gradle run.
set -euo pipefail

root=$(cd "$(dirname "$0")/../.." && pwd)
retry="$root/tools/ci/gradlew-retry.sh"
fixtures="$root/tools/ci/fixtures"

expect_class() {
  local file=$1 want=$2
  local got
  got=$(bash "$retry" --classify "$fixtures/$file")
  if [ "$got" != "$want" ]; then
    echo "classify $file: got '$got', want '$want'" >&2
    exit 1
  fi
}

expect_class kotlin-dsl-plugin-portal.txt plugin
expect_class maven-central-429.txt 429
expect_class test-output-429.txt none
expect_class plugin-typo.txt plugin
expect_class kotlin-dsl-http429.txt 429
expect_class kotlin-dsl-http404.txt plugin
expect_class test-output-http503.txt none

# The wrapper stops after one extra attempt for "plugin was not found",
# keeps going for a 429 block, and does not repeat a stray test 429.
attempts_for() {
  local file=$1
  local dir calls
  dir=$(mktemp -d)
  cat > "$dir/gradlew" << EOF
#!/bin/bash
n=\$(cat "$dir/n" 2>/dev/null || echo 0)
n=\$((n + 1))
echo "\$n" > "$dir/n"
cat "$fixtures/$file"
exit 9
EOF
  chmod +x "$dir/gradlew"
  set +e
  GRADLEW="$dir/gradlew" GRADLEW_RETRY_ATTEMPTS=4 GRADLEW_RETRY_SLEEP=0 \
    bash "$retry" tasks >/dev/null
  set -e
  calls=$(cat "$dir/n")
  rm -rf "$dir"
  echo "$calls"
}

plugin_calls=$(attempts_for kotlin-dsl-plugin-portal.txt)
typo_calls=$(attempts_for plugin-typo.txt)
http_calls=$(attempts_for maven-central-429.txt)
stray_calls=$(attempts_for test-output-429.txt)
stray_http_calls=$(attempts_for test-output-http503.txt)

not_found_calls=$(attempts_for kotlin-dsl-http404.txt)

if [ "$plugin_calls" != 2 ] || [ "$typo_calls" != 2 ] || [ "$not_found_calls" != 2 ] \
  || [ "$http_calls" != 4 ] || [ "$stray_calls" != 1 ] || [ "$stray_http_calls" != 1 ]; then
  echo "attempt counts: plugin=$plugin_calls typo=$typo_calls not_found=$not_found_calls 429=$http_calls stray=$stray_calls stray_http=$stray_http_calls" >&2
  echo "want plugin=2 typo=2 not_found=2 429=4 stray=1 stray_http=1" >&2
  exit 1
fi

# The single retry of an opaque portal failure passes --info. When that log
# shows Gradle's HTTP 429 line, the 429 budget applies.
dir=$(mktemp -d)
cat > "$dir/gradlew" << EOF
#!/bin/bash
n=\$(cat "$dir/n" 2>/dev/null || echo 0)
n=\$((n + 1))
echo "\$n" > "$dir/n"
echo "\$*" >> "$dir/args"
if [[ " \$* " == *" --info "* ]]; then
  cat "$fixtures/kotlin-dsl-http429.txt"
else
  cat "$fixtures/kotlin-dsl-plugin-portal.txt"
fi
exit 9
EOF
chmod +x "$dir/gradlew"
set +e
GRADLEW="$dir/gradlew" GRADLEW_RETRY_ATTEMPTS=4 GRADLEW_RETRY_SLEEP=0 \
  bash "$retry" tasks >/dev/null
set -e
info_calls=$(cat "$dir/n")
first_args=$(sed -n '1p' "$dir/args")
second_args=$(sed -n '2p' "$dir/args")
rm -rf "$dir"
if [ "$info_calls" != 4 ] || [[ "$first_args" == *--info* ]] || [[ "$second_args" != *--info* ]]; then
  echo "info escalation: calls=$info_calls first='$first_args' second='$second_args'" >&2
  exit 1
fi

echo "gradlew-retry classifier ok"
