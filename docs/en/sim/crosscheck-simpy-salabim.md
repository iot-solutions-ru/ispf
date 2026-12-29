> **Language:** Canonical English. Russian edition: [ru/sim/crosscheck-simpy-salabim.md](../../ru/sim/crosscheck-simpy-salabim.md).

# SimPy / Salabim DES cross-check

> **Status:** Test-side only. Hub: [validation-plan.md](validation-plan.md).

Python SimPy and Salabim are **not** ISPF runtime dependencies. They are installed in
**`pr-fast` and nightly CI** (`pip install simpy==4.1.2 salabim==26.0.9 greenlet==3.5.6`) and required there via
`ISPF_DES_CROSSCHECK=1` on the backend job. Locally, without that env flag and without
the packages, DES assertions are skipped (`Assumptions.assumeTrue(false)`).

## Scripts

| Script | Role |
|--------|------|
| `packages/ispf-plugin-sim/src/test/resources/reference/mm1_simpy_reference.py` | Analytical smoke; optional `--des` / `--simpy` |
| `packages/ispf-plugin-sim/src/test/resources/reference/mm1_salabim_reference.py` | Analytical smoke; optional `--des` / `--salabim` |
| `packages/ispf-plugin-sim/src/test/resources/reference/des_models_simpy.py` | Five §5 models + M/M/1 (`--model … --des`) |
| `packages/ispf-plugin-sim/src/test/resources/reference/des_models_salabim.py` | Same models (needs `greenlet`) |
| `tools/sim-crosscheck/mm1_simpy.py` | Workspace helper (same flags) |

Default (no flags) prints analytical KPIs:

```bash
python3 packages/ispf-plugin-sim/src/test/resources/reference/mm1_simpy_reference.py
# → {"source":"analytical","W":2.0,...}
```

## Local DES

```bash
pip install --user simpy==4.1.2 salabim==26.0.9 greenlet==3.5.6
export ISPF_DES_CROSSCHECK=1
./gradlew :packages:ispf-plugin-sim:test --tests com.ispf.plugin.sim.engine.DesCrossCheckTest
```

## Java gate

`DesCrossCheckTest` (**validation** — independent RNGs):

1. Always runs the analytical script smoke (M/M/1 closed form).
2. With `ISPF_DES_CROSSCHECK=1` (CI): missing SimPy/Salabim **fails** the build.
3. Without the flag (local default): missing packages **skip** DES assertions.
4. When DES is available: five §5 models (bank, jobshop, berth, conveyor, assembly) plus
   M/M/1 vs SimPy and Salabim. ISPF uses LXM streams; Python uses its own PRNG. Replication
   indices use **distinct salted seeds** (not the same integer). Gates: overlapping 95% t-CIs
   of mean sojourn across 8 seeds, Welch \(p > 0.05\), sojourn KS \(D \le 0.15\).

`DesImplementationEquivalenceTest` is **not** cross-engine validation: same seed inside ISPF
must reproduce `resultsHash`. Bit-identical ISPF↔Python CRN is not implemented and not claimed.

## JaamSim (opt-in, not CI)

Same five models via `JaamSimDesCrossCheckTest` when `ISPF_JAAMSIM_DES=1` (or jar property).
Not a platform dependency. JDK 25 writes an empty `.rep` — use JDK 17–21 for the subprocess.
See `packages/ispf-plugin-sim/src/test/resources/reference/README.md`.

## Reproducibility honesty

Same-seed ×3 hash equality is gated on **one host** (`GoldenPassportTest` + committed fixture).
**Two-host** bit-identical reproducibility is **unproven** in this repository (artifact
`build/test-results/sim-golden-passport.txt` is for a second host to compare).
