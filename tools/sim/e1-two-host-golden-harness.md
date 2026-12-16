# E1 two-host golden harness (honest)

Bit-identical golden passport comparison across **two distinct hosts/OS** is **not executed**
in this agent/CI environment (single Ubuntu x86_64 VM; no second runner / Docker / QEMU here).

This harness records **placeholders** so a second host can fill hostname + hash rows later.

## Host A (fill when you run)

| Field | Placeholder / how to obtain |
|-------|-----------------------------|
| hostname | `<HOST_A_HOSTNAME>` — `hostname` |
| os/arch | `<HOST_A_OS_ARCH>` — e.g. `Linux/amd64` |
| java | `<HOST_A_JAVA>` — `java -version` |
| modelSha256 | from `GoldenPassportTest` / `reference/golden-delay-chain.fixture.txt` |
| resultsHash | `<HOST_A_RESULTS_HASH>` — same test writes `build/test-results/sim-golden-passport.txt` |
| events | from fixture / test output |
| commit | `<GIT_SHA>` |

## Host B (not available here)

| Field | Placeholder |
|-------|-------------|
| hostname | `<HOST_B_HOSTNAME>` |
| os/arch | `<HOST_B_OS_ARCH>` |
| java | `<HOST_B_JAVA>` |
| resultsHash | `<HOST_B_RESULTS_HASH>` |
| match? | `<YES_OR_NO>` — compare hashes only; do not claim two-host equality until both rows exist |

## Script

```bash
# From repo root on each host:
./tools/sim/e1-two-host-golden-harness.sh
# Writes docs/evidence/sim/e1-golden-host-<hostname>.txt with hostname + hash lines.
```

## Related

- Fixture: `packages/ispf-plugin-sim/src/test/resources/reference/golden-delay-chain.fixture.txt`
- Test: `GoldenPassportTest`
- Status: `docs/en/sim/e1-acceptance-status.md`
