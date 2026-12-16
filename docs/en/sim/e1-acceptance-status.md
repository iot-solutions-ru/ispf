> **Language:** Canonical English. Russian edition: [ru/sim/e1-acceptance-status.md](../../ru/sim/e1-acceptance-status.md).

# ISPF Sim Э1 acceptance status (honest)

Measured on agent host **A** (single Ubuntu x86_64 VM) at commit `05b55bcaf` (and follow-ups on this branch). JaamSim is not a platform core (ADR-0082).

## Host A fingerprint

`cursor` / Ubuntu 24.04.5 LTS / `x86_64` / kernel 6.12.115+. No second OS/runner available here (no Docker/QEMU/podman). **Two-host golden comparison is not executed.**

## Golden passport

| Check | Result |
|-------|--------|
| Pinned `resultsHash` | `9af3b96d068c098035d4c03b93bc59017df96acccd06f4bd593dad0708998e2d` (SHA-256 stream derivation; events=351) |
| 3 same-JVM runs | Pass (`GoldenPassportTest`; print `Linux/amd64 java=25.0.5.1`) |
| Two distinct hosts/OS | **Not executed** — artifact for a second host: `build/test-results/sim-golden-passport.txt` |

## §5 DES vs SimPy / Salabim (local, `ISPF_DES_CROSSCHECK=1`)

**Validation path = independent RNGs.** ISPF uses LXM `SimRandom` streams; SimPy/Salabim use their own generators. Replication indices use **distinct seeds** (ISPF `SEED0+i`, reference `(SEED0+i) XOR salt`) so agreement is not a shared draw schedule. Gates: overlapping 95% t-CI, Welch p>0.05, KS D≤0.15 on sojourns, plus analytical M/M/1 scripts. CI `pr-fast` installs packages and sets the flag.

**Not validation:** same-integer-seed / same-stream ISPF↔Python CRN (engines do not share a PRNG). ISPF↔ISPF reproducibility / CRN is a separate implementation-equivalence check (`DesImplementationEquivalenceTest`).

Table below was measured under the older shared-index seed labeling; re-measure after the independent-seed change before treating numbers as current.

| Model | Engine | ISPF mean (CI) | Ref mean (CI) | Welch_p | KS D |
|-------|--------|----------------|---------------|---------|------|
| mm1 | salabim | 2.0263 [1.9669,2.0857] | 2.0612 [1.9601,2.1623] | 0.4960 | 0.0623 |
| bank | salabim | 1.0055 [0.9912,1.0198] | 1.0017 [0.9859,1.0175] | 0.6777 | 0.0247 |
| jobshop | salabim | 2.8966 [2.7806,3.0125] | 2.9091 [2.8420,2.9761] | 0.8289 | 0.0354 |
| berth | salabim | 5.8804 [5.6593,6.1014] | 5.7910 [5.5749,6.0070] | 0.5052 | 0.0496 |
| conveyor | salabim | 2.3584 [2.2713,2.4455] | 2.3884 [2.2743,2.5024] | 0.6299 | 0.0650 |
| assembly | salabim | 1.0019 [0.9880,1.0159] | 0.9914 [0.9759,1.0069] | 0.2512 | 0.0233 |
| bank | simpy | 1.0055 [0.9912,1.0198] | 1.0017 [0.9859,1.0175] | 0.6777 | 0.0247 |
| jobshop | simpy | 2.8966 [2.7806,3.0125] | 2.9282 [2.8541,3.0022] | 0.5970 | 0.0317 |
| berth | simpy | 5.8804 [5.6593,6.1014] | 5.7910 [5.5749,6.0070] | 0.5052 | 0.0496 |
| conveyor | simpy | 2.3584 [2.2713,2.4455] | 2.3884 [2.2743,2.5024] | 0.6299 | 0.0650 |
| assembly | simpy | 1.0019 [0.9880,1.0159] | 0.9914 [0.9759,1.0069] | 0.2512 | 0.0233 |

## JaamSim §5 (opt-in, JDK 21 subprocess — not shipping)

| Model | ISPF mean (CI) | JaamSim mean (CI) | Welch_p | KS D |
|-------|----------------|-------------------|---------|------|
| bank | 1.0055 [0.9912,1.0198] | 1.0095 [0.9962,1.0228] | 0.6340 | 0.0233 |
| jobshop | 2.8966 [2.7806,3.0125] | 2.9119 [2.8396,2.9843] | 0.7946 | 0.0265 |
| berth | 5.8804 [5.6593,6.1014] | 5.8594 [5.5465,6.1723] | 0.8992 | 0.0608 |
| conveyor | 2.3584 [2.2713,2.4455] | 2.4161 [2.2846,2.5475] | 0.4039 | 0.0829 |
| assembly | 1.0019 [0.9880,1.0159] | 1.0018 [0.9948,1.0089] | 0.9875 | 0.0192 |

## NMTP SYNTHETIC historical

| KPI | DES | Aggregate | \|rel\| |
|-----|-----|-----------|--------|
| Daily loading t/d | 2289.29 | 2292.86 | 0.16% |
| Ship dwell min | 684.33 | 675.08 | 1.37% |

Label **SYNTHETIC** — not customer data, not customer `nm_simulate`.

Equipment is **resource pools** (not named units). Demo pool-slot sum = 24; ~300 fleet stress uses the parameterized generator / overlay under `examples/nmtp-sim/synthetic/` (`EQUIPMENT-SCALE-300.md`, `fleet-scale-300.overlay.json`). Every parameter carries `source: SYNTHETIC` + rationale in JSON and in `PARAMETER-PROVENANCE.md`. This remains an **example bundle**, not a customer delivery.

## Throughput

Documented target ≥ 1e6 full-DES events/s **unchanged**. Local agent ~0.23M TARGET_MISS. Owner exercises on lab; **not an Э1 blocker**; **no lab result claimed**.

## Legacy nmtp-sim SPA

Sources **not** in this repository. In-repo substitute: `SimModelEditorPanel` (JSON). **UI parity not claimed.**

## Docs fact

`pr-fast` **does** `pip install simpy salabim greenlet` and sets `ISPF_DES_CROSSCHECK=1`. Corrected in `crosscheck-simpy-salabim.md` / validation plans.
