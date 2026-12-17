> **Language:** Canonical English. Russian edition: [ru/sim/e3-status.md](../../ru/sim/e3-status.md).

# ISPF Sim E3 — experiment service status (honest)

E3 builds on the **own DES kernel** (E1/E2). No JaamSim. Experiment logic lives in `ispf-plugin-sim`; server wiring stays under `packages/ispf-server/.../sim/`.

## Implemented

| Area | What ships |
|------|------------|
| **Experiment library** | `com.ispf.plugin.sim.experiment.*`: `ExperimentSpec` (factors, `SeedPolicy` INDEPENDENT\|CRN, `StopRule` FIXED\|CI_HALFWIDTH, `useParallel`), `ExperimentRunner` (Monte Carlo, OFAT sensitivity, CRN paired compare), KPI mean + 95% half-width. |
| **In-JVM parallel** | `useParallel=true` fans replications out on a dedicated bounded `ExperimentParallelism` pool (≤ 32 threads) with cooperative cancel (FIXED all-at-once; CI_HALFWIDTH in batches). Single-host only — not `ForkJoinPool.commonPool()`. |
| **Optimizer** | Real `OptimizerApi`: `GRID` (Cartesian factor levels), `GA` (real-coded genetic algorithm — shipped continuous metaheuristic), basic diagonal `CMA_ES` (lab-quality; **not** a claim of Hansen full CMA-ES). Objective = KPI mean sense or CEL over `context.kpi` / `context.params`. Caps: ≤ 2 000 grid cells, ≤ 500 evaluations, ≤ 200 population. Partial grid under the eval cap returns `TRUNCATED` (not `COMPLETED`). |
| **Calibration** | Real `CalibrationApi`: MLE (+ optional LSQ sd refine) for `normal` (mean/sd) and `exponential` (mean) against synthetic or supplied samples — no customer data path. Bad `samples` / missing bound fields → `IllegalArgumentException` (REST 400). |
| **Tests** | CRN seed alignment, CI stop vs fixed cap, OFAT, paired CRN, parallel fixed/cancel, grid/GA/CMA_ES smoke, normal/exp calibration, CRN job result payload, `useParallel` plan round-trip. |
| **REST (async designs)** | `POST .../monte-carlo`, `POST .../sensitivity`, `POST .../crn-compare`, `POST .../optimizer/plan`, `GET .../experiments/{id}` — ACL via `ObjectAccessService`; jobs type `sim_experiment` (optimizer enqueues only; cancel/heartbeat via job executor). |
| **REST (sync library)** | `POST .../calibration` (write ACL when `modelPath` set; auth required otherwise). **Not STUB.** Library callers may still call `OptimizerApi.optimize(...)` in-process. |
| **Enqueue caps** | Monte Carlo / CRN: `maxReplications` ≤ 10 000. Sensitivity: ≤ 1 000 reps/level, ≤ 32 factors, ≤ 50 levels/factor, and Σ(levels)×reps ≤ 50 000. |
| **E1 single run** | `POST /api/v1/sim/experiments` (one `sim_run`) unchanged — async-only on REST. |
| **Console wizard** | SIM_MODEL editor **Experiments** tab (`SimExperimentWizard`): steps for Monte Carlo / sensitivity / CRN / optimizer enqueue via the REST designs above; polls `GET /api/v1/sim/experiments/{id}` until terminal. Native controls match the editor (console accent `#2563eb`). |

## Not claimed / not done

| Criterion | Honesty |
|-----------|---------|
| **32-core SSP ≤ 1h / lab efficiency** | **Not claimed.** `useParallel` uses a bounded in-JVM pool on one host; no efficiency or wall-clock guarantee for a 32-core lab SSP. |
| **Full CMA-ES** | Basic diagonal update only — document GA as the primary continuous metaheuristic; CMA_ES is an optional lab method. |
| **Cross-node fan-out** | Multi-replica child-job split / merge idempotency is **not** production-hardened. |
| **Cross-node CRN guarantees** | CRN is deterministic per replication index in-process; cluster-wide stream alignment is unproven. |

## Harness (opt-in, no SLA)

`tools/sim/e3-scaling-harness.sh` runs FIXED MC with private thread pools (1/2/4/…) and prints wall-time speedup vs sequential. **Not** a 32-core SSP efficiency claim; not part of `pr-fast`.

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
    .useParallel(true)
    .build();
MonteCarloResult result = runner.runMonteCarlo(spec, Map.of(), new AtomicBoolean(false));

OptimizerApi.OptimizationResult opt = OptimizerApi.optimize(model,
    OptimizerApi.OptimizationRequest.fromMap(Map.of(
        "method", "GRID",
        "sense", "MINIMIZE",
        "primaryKpi", "sojourn.mean",
        "replicationsPerCandidate", 5,
        "factors", List.of(Map.of("parameterName", "serversCount", "levels", List.of(1.0, 2.0, 3.0)))
    )),
    new AtomicBoolean(false));
```
