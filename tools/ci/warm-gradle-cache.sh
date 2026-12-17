#!/usr/bin/env bash
# Download plugins and test classpaths once for Driver interop.
# MATRIX_MODULES must match the matrix in .github/workflows/driver-interop.yml.
set -euo pipefail

root=$(cd "$(dirname "$0")/../.." && pwd)
cd "$root"

MATRIX_MODULES=(
  ispf-driver-virtual
  ispf-driver-mqtt
  ispf-driver-modbus
  ispf-driver-modbus-rtu
  ispf-driver-modbus-udp
  ispf-driver-flexible
  ispf-driver-opcua
  ispf-driver-opcua-server
  ispf-driver-ddk
  ispf-driver-snmp
  ispf-driver-bacnet
  ispf-driver-s7
  ispf-driver-http
  ispf-driver-iec104
  ispf-driver-iec104-server
  ispf-driver-dnp3
  ispf-driver-dlms
  ispf-driver-ethernet-ip
  ispf-driver-opc-da
  ispf-driver-opc-bridge
  ispf-driver-gps-tracker
)

# production-gate runs these after the matrix. Resolve them in the same pass.
GATE_MODULES=(
  ispf-driver-stub-kit
  ispf-server
)

tasks=()
for module in "${MATRIX_MODULES[@]}" "${GATE_MODULES[@]}"; do
  tasks+=(":packages:${module}:resolveCiDependencyCache")
done

bash tools/ci/gradlew-retry.sh \
  --init-script tools/ci/resolve-ci-dependency-cache.init.gradle \
  "${tasks[@]}" \
  --no-daemon

bash tools/ci/gradle-dep-cache.sh pack build/ci/gradle-dep-cache.tgz
