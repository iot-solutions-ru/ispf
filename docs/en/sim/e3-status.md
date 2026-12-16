# ISPF Sim E3 — experiment service status (honest)

E3 builds on the **own DES kernel** (E1/E2). No JaamSim. Experiment logic lives in `ispf-plugin-sim`; server wiring stays under `packages/ispf-server/.../sim/`.

## Implemented in this foundation

| Area | What ships |
|------|------------|
| **Experiment library** | `com.ispf.plugin.sim.experiment.*`: `ExperimentSpec` (factors, `SeedPolicy` INDEPENDENT\|CRN, `StopRule` FIXED\|CI_HALFWIDTH), `ExperimentRunner` (Monte Carlo, OFAT sensitivity, CRN paired compare), KPI mean + 95% half-width, stubs `OptimizerApi` / `CalibrationApi`. |
| **Tests** | Unit tests: CRN seed alignment, CI stop vs fixed cap, OFAT table rows, paired CRN diff. |
| **REST (async)** | `POST /api/v1/sim/experiments/monte-carlo`, `POST /api/v1/sim/experiments/sensitivity`, `GET /api/v1/sim/experiments/{id}` — ACL via `ObjectAccessService`; jobs type `sim_experiment` on `platform_jobs`. |
| **Enqueue caps** | Monte Carlo: `maxReplications` ≤ 10 000. Sensitivity: ≤ 1 000 reps/level, ≤ 32 factors, ≤ 50 levels/factor, and Σ(levels)×reps ≤ 50 000. `minReplications` > `maxReplications` → 400. |
| **E1 single run** | `POST /api/v1/sim/experiments` (one `sim_run`) unchanged — async-only on REST. |
| **Stubs** | `POST .../experiments/optimizer/plan`, `POST .../experiments/calibration` return `STUB` JSON (no search); require authentication (write ACL when `modelPath` is present). |

## Not claimed / not done

| Criterion | Honesty |
|-----------|---------|
| **32-core SSP ≤ 1h** | **Not claimed.** MVP runs replications **sequentially** in one JVM per `sim_experiment` job. |
| **Optimizer / calibration** | **Stub APIs only** — no numerical optimization or MLE. |
| **Parallel replication fan-out** | Design sketched in `ParallelExperimentFanOut`; optional multi-replica `platform_jobs` split is **not** production-hardened (no child-job merge idempotency in this slice). |
| **ForkJoin inside runner** | **Not implemented** (`useForkJoin` is planned only). Library path is single-threaded per design job. |
| **Console UI** | No experiment wizard; API/library first. |
| **Cross-node CRN guarantees** | CRN is deterministic per replication index in-process; cluster-wide stream alignment is unproven. |

## Related docs

- E1: `docs/en/sim/e1-acceptance-status.md`
- E2: `docs/en/sim/e2-status.md`
- Jobs: `docs/en/decisions/0031-cluster-replica-roles-platform-jobs.md`

## Library-first usage (no Spring)

```java
CompiledSimModel model = ...;
ExperimentRunner runner = new ExperimentRunner(model);
ExperimentSpec spec = ExperimentSpec.builder()
    .baseSeed(42L)
    .stopRule(StopRule.CI_HALFWIDTH)
    .minReplications(5)
    .maxReplications(200)
    .primaryKpi("sojourn.mean")
    .ciHalfWidthTarget(0.1)
    .build();
MonteCarloResult result = runner.runMonteCarlo(spec, Map.of(), new AtomicBoolean(false));
```