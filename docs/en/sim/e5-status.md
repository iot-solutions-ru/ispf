> **Language:** Canonical English. Russian edition: [ru/sim/e5-status.md](../../ru/sim/e5-status.md).

# ISPF Sim E5 — digital twin connector status (honest)

E5 adds digital-twin hooks in `ispf-plugin-sim` (`com.ispf.plugin.sim.twin.*`) plus thin server façades (`SimTwinService`, `/api/v1/sim/twin/*`, agent tools). **No industry / ERP Java** is added to `ispf-server` core.

Guides (not just status): [platform-integration.md](platform-integration.md) · [analyst-guide.md](analyst-guide.md) · [bundle-author-guide.md](bundle-author-guide.md) · [api-reference.md](api-reference.md) · [README.md](README.md).

## Implemented

| Area | What ships |
|------|------------|
| **Live-state connector** | **Tree is the source.** Production resolve uses `SimTwinBindingService` (PlatformRef / Object Query / `VariableHistoryService` via `SimObjectAccess`). Library `LiveStateMapper` remains for lab/tests. REST `/twin/map` requires `modelPath`; optional object-tree `snapshot` is a **thin import into tree variables**, then resolve from the tree. Table-format snapshots and mapping/snapshot as a parallel engine channel are **rejected**. |
| **LiveStateAdapter SPI** | `LiveStateAdapter#pull()` → `LiveStateSnapshot`. Lab: `SyntheticLiveStateAdapter`. Platform: **`TreeLiveStateAdapter`** + **`SimTwinBindingService`** (ACL + tenant isolation). **No** SAP/1C/MTL drivers in `ispf-server`. |
| **Bindings / population** | sim-model-v1 root `bindings` (PlatformRef / OQ aggregate / history aggregate) and `population` (OQ `from`, stable id = object path, optional `templateId`). Resolved by `SimTwinBindingService`; reproducibility blob on `sim_runs.input_snapshot_json` (audit copy of tree-resolved inputs). |
| **Results on objects** | Every completed/failed `sim_run` mirrors status/KPI/forecast onto the SIM_MODEL hub (`simLastRunStatus`, `simKpiJson`, `simForecastValue`, …) via `SimRunResultMirror`. Opt-in `writeBack` still targets CUSTOM twins / `sim-forecast-v1` — **never DEVICE**. |
| **Events / jobs** | `runCompleted` / `runFailed` / `forecastDeviation` via `EventService`. `PlatformJobExecutor` extension; sim jobs use `callForOwnerPath`. |
| **Completeness report** | `LiveStateMapper#completeness` — `coveragePct`, `bound`, `missing`, `totalBindings`. |
| **Configurable init target** | Mapper `initTarget` / `initTargetSuffix` (default `.tons`); per-store `targetSuffix` override for `initMapRows`. |
| **Rolling horizon** | `RollingHorizonPlan` / `RollingHorizonWindow` / `RollingHorizonRunner` + `WarmStartState`. Per-window DES horizon = `durationMinutes`; optional warm-start carries `store.*.tons` and `resource.*.capacity` → next window. Sync caps: max **48** windows, **1440** min/window, **10080** min total (over → 400). Cancel: `AtomicBoolean` plumbed through runner/`SimTwinService.runRollingHorizon(body, cancel)`. |
| **preferLive / collision mode** | `WarmStartCollisionMode`: **CARRY_WINS** (default) or **LIVE_WINS**. REST/agent: `preferLive` boolean or `warmStartCollision`. Wired through `WarmStartState.mergeOverlay`, `RollingHorizonRunner`, `SimTwinService`, agent schema. |
| **Horizon override** | `Replication#run(..., Double horizonMinutes)` / `CompiledSimModel#run` overload. |
| **Plan/fact stub** | `PlanFactKpiComparator` + `DefaultStub`; default absolute tolerance **0** (relative 5%); `docs/en/sim/mes-plan-fact-compare-stub.md`. |
| **REST** | `POST /api/v1/sim/twin/map`, `/twin/rolling-horizon`, `/twin/plan-fact`, `/twin/bind-preview` — **`modelPath` required** for map/rolling-horizon/bind-preview; ACL on that path. |
| **Agent tools** | `sim_map_live_state`, `sim_run_rolling_horizon`, `sim_compare_plan_fact`, **`sim_bind_preview`**. |
| **Console** | Inspector **Simulation** tab (CUSTOM / INSTANCE / SIM_MODEL); model editor Twin tab for bindings/population pickers (en/ru/de/zh). |
| **Tests** | `LiveStateMapperTest`, `SyntheticLiveStateAdapterTest`, `RollingHorizonPlanTest` (CARRY_WINS + LIVE_WINS), `PlanFactKpiComparatorTest`, `SimControllerAclTest` twin cases. |

## Rolling horizon — honesty

| Claim | Actual behavior |
|-------|-----------------|
| Window `durationMinutes` drives DES horizon | **Yes** — per-run override |
| End-of-window store/resource state seeds next window | **Yes** when `warmStart=true` (default) |
| Collision: carry vs live | **CARRY_WINS** by default (repeated snapshot cannot wipe carry). **LIVE_WINS** when `preferLive=true` / `warmStartCollision=LIVE_WINS` |
| Window `startOffsetMinutes` advances model calendar | **No** — every window still starts at model time 0 |
| Wall-clock / MES shift sync | **No** — offsets are model minutes for schedule + seed mix only |

## Not claimed / not done

| Topic | Honesty |
|-------|---------|
| **Customer ERP adapters** | Snapshots are caller-supplied JSON or integrator `LiveStateAdapter`s; no SAP/1C/MTL drivers in core. |
| **Scheduled object-tree pull** | Binding resolve runs at `sim_run` job start; no separate cron pull yet. BPMN/schedule triggers reuse `platform_jobs`. |
| **Future-timestamped forecasts in history** | Not claimed — write-back writes current values only until the historian store is verified for future ts. |
| **Certified twin accuracy** | Mapping rules are integrator-defined. |
| **Entity / queue carry** | Warm-start exports store levels + resource capacities only — not in-flight entities. |

## Related

- [Platform integration](platform-integration.md) (no-bypass audit checklist)
- [API reference](api-reference.md)
- E4 libraries: [e4-status.md](e4-status.md)
- Plan/fact stub: [mes-plan-fact-compare-stub.md](mes-plan-fact-compare-stub.md)
- E3 experiments: [e3-status.md](e3-status.md)
- ADR [0082](../decisions/0082-custom-des-sim-engine.md) · [0083](../decisions/0083-sim-model-v1-format.md)

## Usage

```java
LiveStateAdapter adapter = SyntheticLiveStateAdapter.yardTons(42L);
LiveStateSnapshot snap = adapter.pull();
LiveStateConnector connector = LiveStateConnector.fromMappingDocument(mappingDoc);
var inputs = connector.mapper().map(snap);

RollingHorizonPlan plan = RollingHorizonPlan.fromDocument(planDoc);
new RollingHorizonRunner(model, true, WarmStartCollisionMode.LIVE_WINS)
    .run(plan, idx -> inputs, cancel);
```

REST (auth required; `modelPath` required for tree live-state):

```
POST /api/v1/sim/twin/map              # modelPath required; optional object-tree snapshot = thin import
POST /api/v1/sim/twin/rolling-horizon  # modelPath required; tree bindings; preferLive / warmStartCollision
POST /api/v1/sim/twin/plan-fact
POST /api/v1/sim/twin/bind-preview     # resolve bindings/population against live tree
```
