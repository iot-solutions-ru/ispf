# SimPy / Salabim DES cross-check

> **Status:** Test-side only. Hub: [validation-plan.md](validation-plan.md).

Python SimPy and Salabim are **not** ISPF runtime dependencies and are **not** installed in `pr-fast` CI. The default gate is analytical M/M/1 JSON from the reference scripts.

## Scripts

| Script | Role |
|--------|------|
| `packages/ispf-plugin-sim/src/test/resources/reference/mm1_simpy_reference.py` | Analytical smoke; optional `--des` / `--simpy` |
| `packages/ispf-plugin-sim/src/test/resources/reference/mm1_salabim_reference.py` | Analytical smoke; optional `--des` / `--salabim` |
| `tools/sim-crosscheck/mm1_simpy.py` | Workspace helper (same flags) |

Default (no flags) prints analytical KPIs:

```bash
python3 packages/ispf-plugin-sim/src/test/resources/reference/mm1_simpy_reference.py
# → {"source":"analytical","W":2.0,...}
```

## Local DES

```bash
pip install --user simpy          # and/or: pip install --user salabim
python3 .../mm1_simpy_reference.py --des --lambda 0.5 --mu 1 --horizon 20000 --seed 1000
# → {"source":"simpy","W":...,"departures":...,"seed":1000,"horizon":20000}
python3 .../mm1_simpy_reference.py --des --compare-welch --seeds 8
```

## Java gate

`DesCrossCheckTest`:

1. Always runs the analytical script smoke.
2. Tries `python3 script --des`. If the package is missing, the DES assertion is **aborted** (`Assumptions.assumeTrue(false)`) with a message that SimPy/Salabim are **not** in CI — that path is **not** a green DES cross-check.
3. When DES is available: runs ISPF M/M/1 for the same λ, μ, horizon, seeds and asserts `|W_ispf - W_ref| / W_ref < 0.2` (or overlapping seed bands). With enough seeds, document Welch \(p > 0.05\) locally; CI does not require it.

## Reproducibility honesty

Same-seed ×3 hash equality is gated on **one host** (`MmQueueTest` / `GoldenPassportTest`). **Two-host** bit-identical reproducibility is **unproven** in this repository.
