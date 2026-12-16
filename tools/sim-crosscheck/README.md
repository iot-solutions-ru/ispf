# Sim cross-check (test-side only)

Python SimPy / Salabim references for CI. **Not** runtime dependencies of ISPF.

Primary CI gate lives in `packages/ispf-plugin-sim` tests:

- `src/test/resources/reference/mm1_simpy_reference.py` — always prints analytical M/M/1; optional `--simpy`
- `src/test/resources/reference/mm1_salabim_reference.py` — always prints analytical M/M/1; optional `--salabim`
- `GoldenPassportTest.ciGateRunsPythonAnalyticalReferenceScripts` runs both via `python3` in the default suite

Optional workspace script (skipped if SimPy missing):

```bash
python tools/sim-crosscheck/mm1_simpy.py
```
