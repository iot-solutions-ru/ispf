# §5 DES reference scripts (test-only)

Python SimPy / Salabim models used by `DesCrossCheckTest`. They are **not** runtime
dependencies of ISPF. CI installs them with `pip install simpy salabim greenlet` in the
backend job only.

## Engines

| Engine | Status |
|--------|--------|
| SimPy | Required in CI — five §5 models + M/M/1; Welch + 95% CI on seed-mean W; two-sample KS on sojourn samples |
| Salabim | Required in CI — same five §5 models + M/M/1 (same gates) |
| JaamSim | Headless **probe only** (`JaamSimHeadlessProbeTest`, tag `jaamsim`, run `-PincludeTags=jaamsim`). Default `Main-Class: com.jaamsim.ui.GUIFrame` throws `java.awt.HeadlessException` at `GUIFrame.main` under `-Djava.awt.headless=true` (calls `Toolkit.getScreenSize()`). Non-GUI path `-headless -batch <cfg>` exits 0 on JaamSim v2026-09. **Not** wired into §5 KPI parity / pr-fast: no Maven Central artifact (~19 MB GitHub release JAR), no stable JSON KPI contract for the five models. Override jar with `-Dispf.jaamsim.jar=/path/to/JaamSim2026-09.jar`. |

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
