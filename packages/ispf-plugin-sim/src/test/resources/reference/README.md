# §5 DES reference scripts (test-only)

Python SimPy / Salabim models used by `DesCrossCheckTest`. They are **not** runtime
dependencies of ISPF. CI installs them with `pip install simpy salabim greenlet` in the
backend job only.

## Engines

| Engine | Status |
|--------|--------|
| SimPy | Required in CI — five §5 models + M/M/1; **independent RNG** (Python `random`, distinct salted seeds vs ISPF); Welch + 95% CI on seed-mean W; two-sample KS on sojourn samples. Same-seed ISPF↔SimPy is **not** validation. |
| Salabim | Required in CI — same five §5 models + M/M/1 (same gates) |
| JaamSim | Opt-in (any one): `ISPF_JAAMSIM_DES=1`, `ISPF_JAAMSIM_PROBE=1`, `-Dispf.jaamsim.jar=…` / `-Pispf.jaamsim.jar=…`, or `-PincludeTags=jaamsim`. Env/property opt-in lifts the `jaamsim` tag exclude and is declared as `test` task `inputs.property` so a prior green default run is not UP-TO-DATE when you flip the flag (else use `--rerun-tasks`). Gradle forwards `ispf.jaamsim.jar` and `ispf.jaamsim.java` into the forked test JVM. `JaamSimDesCrossCheckTest` runs the five §5 models (`jaamsim/*.cfg.template`) headless with the same Welch/CI/KS gates as SimPy/Salabim. **Concrete limit:** JaamSim 2026-09 exits 0 with an empty `.rep` on JDK 25 — subprocess must use JDK 17–21 (`-Dispf.jaamsim.java=…`; auto-detects `/usr/lib/jvm/java-21-openjdk-amd64`). GUI `HeadlessException` vs `-headless -batch` covered by `JaamSimHeadlessProbeTest`. Jar sha256 pinned; **not** in default pr-fast. Conveyor: `FirstDowntime { 95 s }` + `Interval { 100 s }` / `Duration { 5 s }` and `ForcedBreakdownList` (finish current service, then full 5 s down — may slightly overrun the 100 s mark vs ISPF’s hard close at 100; mean-KPI gates still apply). Do not use `OpportunisticBreakdownList` here (waits for an empty queue and can skip the window under load). |
| Golden | `golden-delay-chain.fixture.txt` pins `resultsHash`; three same-JVM runs must match. Artifact `build/test-results/sim-golden-passport.txt` is for a second host to compare — pr-fast alone is not a two-host claim. |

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
