#!/usr/bin/env bash
set -euo pipefail
ref="${1:?Image reference required}"
VERSION="${2:?Version required}"
docker run --rm --entrypoint sh "$ref" -c 'test -f /opt/ispf/drivers/ispf-driver-virtual/driver-pack.json'
cid=$(docker run -d -p 127.0.0.1::8080 -e ISPF_BOOTSTRAP_FIXTURES_ENABLED=true "$ref")
cleanup() {
  result=$?
  if (( result != 0 )); then
    docker logs --tail 200 "$cid" || true
  fi
  docker rm -fv "$cid" >/dev/null
  exit "$result"
}
trap cleanup EXIT
port=$(docker port "$cid" 8080/tcp | cut -d: -f2)
python3 tools/ci/candidate_smoke.py "$port" "$VERSION"
node apps/web-console/scripts/candidate-ui.mjs "$port"
