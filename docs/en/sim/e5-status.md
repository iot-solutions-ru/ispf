# ISPF Sim E5 — digital twin connector status (honest)

E5 adds digital-twin hooks in `ispf-plugin-sim` (`com.ispf.plugin.sim.twin.*`) plus thin server façades (`SimTwinService`, `/api/v1/sim/twin/*`, agent tools). **No industry / ERP Java** is added to `ispf-server` core.

## Implemented

| Area | What ships |
|------|------------|
| **Live-state connector** | `LiveStateSnapshot`, `LiveStateMapper`, `LiveStateConnector` — object-tree or table snapshot JSON → `params` + store `initState`. Unknown snapshot `format` and blank mapping fields are rejected. |
| **LiveStateAdapter SPI** | `LiveStateAdapter#pull()` → `LiveStateSnapshot`. Lab impl: `SyntheticLiveStateAdapter` (deterministic seed/tick feed). **Server:** `ObjectTreeLiveStateAdapter` builds snapshots from the live object tree (explicit paths + type/parent selectors) with ACL — no cross-tenant reads. **Not** registered via `ServiceLoader` / Spring bean yet — callers / `SimTwinService` construct adapters. **No** SAP/1C/MTL drivers in `ispf-server`. |
| **treeBindings** | sim-model-v1 section (ADR-0084): resource pools / agent populations from tree twins; stable id = object path; `TreeBindingExpander` sets capacity from unit count. DES seize stays pool-shaped. |
| **Write-back** | `treeBindings.writeBack` **off by default**; opt-in via model or REST; `ObjectTreeSimWriteBack` + `VariableMemberAccessService.requireWrite`. |
| **Completeness report** | `LiveStateMapper#completeness` — `coveragePct`, `bound`, `missing`, `totalBindings`. |
| **Configurable init target** | Mapper `initTarget` / `initTargetSuffix` (default `.tons`); per-store `targetSuffix` override for `initMapRows`. |
| **Rolling horizon** | `RollingHorizonPlan` / `RollingHorizonWindow` / `RollingHorizonRunner` + `WarmStartState`. Per-window DES horizon = `durationMinutes`; optional warm-start carries `store.*.tons` and `resource.*.capacity` → next window. Sync caps: max **48** windows, **1440** min/window, **10080** min total (over → 400). Cancel: `AtomicBoolean` plumbed through runner/`SimTwinService.runRollingHorizon(body, cancel)`. |
| **preferLive / collision mode** | `WarmStartCollisionMode`: **CARRY_WINS** (default) or **LIVE_WINS**. REST/agent: `preferLive` boolean or `warmStartCollision`. Wired through `WarmStartState.mergeOverlay`, `RollingHorizonRunner`, `SimTwinService`, agent schema. |
| **Horizon override** | `Replication#run(..., Double horizonMinutes)` / `CompiledSimModel#run` overload. |
| **Plan/fact stub** | `PlanFactKpiComparator` + `DefaultStub`; default absolute tolerance **0** (relative 5%); `docs/en/sim/mes-plan-fact-compare-stub.md`. |
| **REST** | `POST /api/v1/sim/twin/map`, `/twin/rolling-horizon`, `/twin/plan-fact`, `/twin/pull`, `/twin/bind`, `/twin/write-back` via `SimTwinService` + ACL (`modelPath` when present). |
| **NMTP tree twins** | `examples/nmtp-sim/object-tree-fleet/` — ~300 SYNTHETIC `CUSTOM` equipment objects + tree-bound model; IT creates a scaled subset, binds, asserts per-pool counts + optional write-back. |
| **Agent tools** | `sim_map_live_state`, `sim_run_rolling_horizon`, `sim_compare_plan_fact` (`AgentSimTwinTools`, analytics pack). Pull/bind/write-back tools not added yet. |
| **Tests** | `LiveStateMapperTest`, `SyntheticLiveStateAdapterTest`, `TreeBindingExpanderTest`, `RollingHorizonPlanTest` (CARRY_WINS + LIVE_WINS), `PlanFactKpiComparatorTest`, `NmtpObjectTreeFleetIntegrationTest`, `SimControllerAclTest` twin cases. |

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
| **Customer ERP adapters** | Snapshots are caller-supplied JSON, `ObjectTreeLiveStateAdapter`, or integrator `LiveStateAdapter`s; no SAP/1C/MTL drivers in core. |
| **Scheduled object-tree pull** | No ISPF cron job; integrators / REST pull on demand. |
| **Per-unit seize** | Tree twins set pool capacity + metadata / write-back; DES does **not** seize `crane-017` individually. |
| **Certified twin accuracy** | Mapping rules are integrator-defined. |
| **Entity / queue carry** | Warm-start exports store levels + resource capacities only — not in-flight entities. |
| **Agent tools for pull/bind** | REST only for `/twin/pull|bind|write-back` in this slice. |

## Related

- E4 libraries: `docs/en/sim/e4-status.md`
- Plan/fact stub: `docs/en/sim/mes-plan-fact-compare-stub.md`
- E3 experiments: `docs/en/sim/e3-status.md`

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

REST (auth required; ACL when `modelPath` is set):

```
POST /api/v1/sim/twin/map
POST /api/v1/sim/twin/rolling-horizon   # body may include preferLive / warmStartCollision
POST /api/v1/sim/twin/plan-fact
POST /api/v1/sim/twin/pull             # object-tree live snapshot
POST /api/v1/sim/twin/bind             # expand treeBindings; optional run + writeBack
POST /api/v1/sim/twin/write-back       # opt-in KPI write onto variables
```
