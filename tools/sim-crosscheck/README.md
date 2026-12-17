# Sim cross-check (test-side only)

Python SimPy / Salabim references for CI. **Not** runtime dependencies of ISPF.
**SimPy/Salabim are not installed in pr-fast CI.**

Primary scripts:

- `packages/ispf-plugin-sim/src/test/resources/reference/mm1_simpy_reference.py`
- `packages/ispf-plugin-sim/src/test/resources/reference/mm1_salabim_reference.py`

Flags:

| Flag | Behaviour |
|------|-----------|
| (none) | Analytical JSON smoke |
| `--des` / `--simpy` / `--salabim` | Real DES when package importable; exit 0 with `{source,W,Wq?,L?,departures,seed,horizon}` |
| `--compare-welch` | Multi-seed mean W + Welch note |

Java: `DesCrossCheckTest` (analytical always; DES aborts via Assumptions when missing).

Docs: `docs/en/sim/crosscheck-simpy-salabim.md`.

```bash
python tools/sim-crosscheck/mm1_simpy.py
python tools/sim-crosscheck/mm1_simpy.py --des
```
