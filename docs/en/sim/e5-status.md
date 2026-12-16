# ISPF Sim E5 — digital twin connector status (honest)

E5 adds digital-twin hooks in `ispf-plugin-sim` (`com.ispf.plugin.sim.twin.*`) plus thin server façades (`SimTwinService`, `/api/v1/sim/twin/*`, agent tools). **No industry / ERP Java** is added to `ispf-server` core.

## Implemented

| Area | What ships |
|------|------------|
| **Live-state connector** | `LiveStateSnapshot`, `LiveStateMapper`, `LiveStateConnector` — object-tree or table snapshot JSON → `params` + store `initState`. Unknown snapshot `format` and blank mapping fields are rejected. |
| **Completeness report** | `LiveStateMapper#completeness` — `coveragePct`, `bound`, `missing`, `totalBindings`. |
| **Configurable init target** | Mapper `initTarget` / `initTargetSuffix` (default `.tons`); per-store `targetSuffix` override for `initMapRows`. |
| **Rolling horizon** | `RollingHorizonPlan` / `RollingHorizonWindow` / `RollingHorizonRunner` + `WarmStartState`. Per-window DES horizon = `durationMinutes`; optional warm-start carries `store.*.tons` and `resource.*.capacity` → next window. Sync caps: max **48** windows, **1440** min/window, **10080** min total (over → 400). Cancel: `AtomicBoolean` plumbed through runner/`SimTwinService.runRollingHorizon(body, cancel)`. |
| **Horizon override** | `Replication#run(..., Double horizonMinutes)` / `CompiledSimModel#run` overload. |
| **Plan/fact stub** | `PlanFactKpiComparator` + `DefaultStub`; default absolute tolerance **0** (relative 5%); `docs/en/sim/mes-plan-fact-compare-stub.md`. |
| **REST** | `POST /api/v1/sim/twin/map`, `/twin/rolling-horizon`, `/twin/plan-fact` via `SimTwinService` + ACL (`modelPath` when present). |
| **Agent tools** | `sim_map_live_state`, `sim_run_rolling_horizon`, `sim_compare_plan_fact` (`AgentSimTwinTools`, analytics pack). |
| **Tests** | `LiveStateMapperTest`, `RollingHorizonPlanTest`, `PlanFactKpiComparatorTest`, `SimControllerAclTest` twin cases. |

## Rolling horizon — honesty

| Claim | Actual behavior |
|-------|-----------------|
| Window `durationMinutes` drives DES horizon | **Yes** — per-run override |
| End-of-window store/resource state seeds next window | **Yes** when `warmStart=true` (default); warm-start **wins** over a repeated live snapshot (live params that collide are ignored — flag to prefer live is deferred) |
| Window `startOffsetMinutes` advances model calendar | **No** — every window still starts at model time 0 |
| Wall-clock / MES shift sync | **No** — offsets are model minutes for schedule + seed mix only |

## Not claimed / not done

| Topic | Honesty |
|-------|---------|
| **Customer ERP adapters** | Snapshots are caller-supplied JSON; no SAP/1C/MTL drivers in core. |
| **Live object-tree pull** | No scheduled ISPF job; integrators fetch snapshots and call REST/library. |
| **Certified twin accuracy** | Mapping rules are integrator-defined. |
| **Entity / queue carry** | Warm-start exports store levels + resource capacities only — not in-flight entities. |

## Related

- E4 libraries: `docs/en/sim/e4-status.md`
- Plan/fact stub: `docs/en/sim/mes-plan-fact-compare-stub.md`
- E3 experiments: `docs/en/sim/e3-status.md`

## Usage

```java
LiveStateConnector connector = LiveStateConnector.fromMappingDocument(mappingDoc);
var inputs = connector.connect(snapshotDoc);
var completeness = connector.mapper().completeness(LiveStateSnapshot.fromDocument(snapshotDoc));
model.run(seed, inputs.params(), inputs.initState(), cancel, null, windowMinutes);

RollingHorizonPlan plan = RollingHorizonPlan.fromDocument(planDoc);
new RollingHorizonRunner(model, true).run(plan, idx -> inputs, cancel);
```

REST (auth required; ACL when `modelPath` is set):

```
POST /api/v1/sim/twin/map
POST /api/v1/sim/twin/rolling-horizon
POST /api/v1/sim/twin/plan-fact
```
