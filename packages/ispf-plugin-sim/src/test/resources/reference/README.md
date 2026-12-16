# §5 DES reference scripts (test-only)

Python SimPy / Salabim models used by `DesCrossCheckTest`. They are **not** runtime
dependencies of ISPF. CI installs them with `pip install simpy salabim greenlet` in the
backend job only.

## Engines

| Engine | Status |
|--------|--------|
| SimPy | Required in CI — five §5 models + M/M/1; Welch + 95% CI on seed-mean W; two-sample KS on sojourn samples |
| Salabim | Required in CI — same five §5 models + M/M/1 (same gates) |
| JaamSim | Opt-in headless probe only (`JaamSimHeadlessProbeTest`): set `ISPF_JAAMSIM_PROBE=1` **or** `-Dispf.jaamsim.jar=…`, and/or `-PincludeTags=jaamsim`. Default `GUIFrame.main` throws `java.awt.HeadlessException` under `-Djava.awt.headless=true`; `-headless -batch <cfg>` exits 0 on v2026-09 (sha256 pinned). **Not** in pr-fast / §5 KPI parity. |

## Scripts

- `mm1_simpy_reference.py` / `mm1_salabim_reference.py` — analytical smoke + `--des`
- `des_models_simpy.py` — `--model mm1|bank|jobshop|berth|conveyor|assembly --des` (emits `sojourns`)
- `des_models_salabim.py` — same models (requires `greenlet`)

## Distribution gate

Seed-mean KS with n=8 and D&lt;0.75 is underpowered and is **not** used. Gates are:

1. 95% t-CI overlap of mean sojourn across 8 seeds
2. Welch two-sample p &gt; 0.05 on those seed means
3. Two-sample KS **D** on sink sojourn samples (one seed each) ≤ 0.15

**Limitation:** ISPF and SimPy/Salabim use independent RNG streams. At n≈4 000
completions, asymptotic KS p-values reject even small shape discrepancies
(D≈0.05–0.07 → p≪0.01) that do not move mean W. The p-value is printed for
transparency; the hard distribution gate is the effect-size bound on D, together
with Welch on seed-mean KPIs.
