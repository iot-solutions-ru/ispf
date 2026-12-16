# §5 DES reference scripts (test-only)

Python SimPy / Salabim models used by `DesCrossCheckTest`. They are **not** runtime
dependencies of ISPF. CI installs them with `pip install simpy salabim` in the
backend job only.

## Engines

| Engine | Status |
|--------|--------|
| SimPy | Required in CI — five §5 models + M/M/1 |
| Salabim | Required in CI — M/M/1 + bank |
| JaamSim | **Not wired.** JaamSim is a desktop Java application without a headless Maven/PyPI artifact suitable for pr-fast (large download, GUI-centric, no stable CLI JSON KPI contract). Claiming parity would require shipping a pinned JaamSim binary and model XML outside this test contour. |

## Scripts

- `mm1_simpy_reference.py` / `mm1_salabim_reference.py` — analytical smoke + `--des`
- `des_models_simpy.py` — `--model mm1|bank|jobshop|berth|conveyor|assembly --des`
- `des_models_salabim.py` — `--model mm1|bank --des`
