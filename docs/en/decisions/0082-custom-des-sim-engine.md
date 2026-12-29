# ADR-0082: Custom DES simulation engine (ISPF Sim)

## Status

**Accepted** (amended 2026-12-16) — Э0–Э6 ISPF Sim; twin integration via `SimObjectAccess` / `PlatformJobExecutor`.

## Context

Customers need discrete-event simulation (DES) inside ISPF for planning, twin forecasts, and resource sizing (first target: NMTP metals export). Embedding JaamSim, SimPy, or Salabim would add license and runtime coupling; the product choice is a **first-party DES kernel**, with those engines used only as **test-side references**.

A digital twin in ISPF is a **CUSTOM** object stamped from an **INSTANCE** blueprint (SINGLETON = solution logic hub; MIXIN = variables/rules). Per [0060](0060-solution-authoring-constraints.md), **DEVICE** holds only driver / raw telemetry — never twin logic or sim write-back targets.

Related: [0001-app-platform-boundary](0001-app-platform-boundary.md) (generic engines in platform, industry logic as data), [0047-custom-bpmn-subset-engine](0047-custom-bpmn-subset-engine.md) (own BPMN subset precedent), [0048](0048-server-modularization-seams.md) (AI `ObjectTreePort` seam).

## Decision

1. **Own DES kernel** in `packages/ispf-plugin-sim` (pure Java, no Spring). Spring/REST services live under `com.ispf.server.sim` inside `packages/ispf-server`. Tree / history / automation access for twin bindings goes through **`SimObjectAccess`** in `ispf-server-spi` (same seam style as `WorkflowObjectAccess` — no direct `ObjectManager` import from sim integration code). Job types are handled by **`PlatformJobExecutor`** beans; the worker scheduler no longer hardcodes `report_run` / `sim_run`. Sim jobs wrap work in `ObjectTreeTenantContext.callForOwnerPath(modelPath, …)` so background execution runs as the model owner. The product document’s names `ispf-sim-engine` / `ispf-sim-server` are aliases in prose only.
2. **Model as data:** declarative JSON `sim-model-v1` on `ObjectType.SIM_MODEL` (`sim-model-v1` intrinsic), also deployable via bundle section `simModels[]`. Industry models (e.g. NMTP) are application bundles — **no** industry Java in `ispf-server`.
3. **CEL** from `ispf-expression` is a **compile-time** dependency of the plugin: expressions compile once at model load; the hot path only evaluates. (Unlike workflow, where CEL is injected from the server layer.)
4. **Execution:** replications run as `platform_jobs` type `sim_run` on replicas with the `jobs` capability (`compute` / `unified`). Progress: job `result`/payload progress fields + hub variables on the experiment SINGLETON (visible over `/ws/objects`). Cancellation: job status `CANCELLED` + cooperative cancel flag. Extend RUNNING reclaim via heartbeat/`expires_at` refresh (default TTL 1800 s is too short for long horizons without heartbeat).
5. **AuthZ:** reuse `ObjectAccessService` + function `invokeRoles`; **no** new `sim-*` platform roles in Э1. REST paths are canonicalized via `TenantVirtualRootService` before ACL. Starting or cancelling a run requires **write** on the model path (not read-only VIEWER); reads/export stay on read.
6. **Storage:** platform tables `sim_*` in PostgreSQL (H2 inherits the PG Flyway pack). ClickHouse is **not** required for Э1.
7. **Package naming:** distribution code lives in `com.ispf.plugin.sim.distribution` (not `…sim.dist`) because repository `.gitignore` excludes `dist/` directories.
8. **RNG:** `java.util.random` LXM (`L64X128MixRandom`), master seed per replication, per-element streams derived from master seed + stable element id (CRN-friendly). Streams are **cached** for the life of a replication so successive samples advance one sequence (not re-seeded per call).
   - **Stream seed derivation** (replaces a weak multiplicative `31*h+char` fold):  
     `elementSeed = LE64( first 8 bytes of SHA-256( UTF-8(streamName) || 0x00 || LE64(masterSeed) ) )`.  
     UTF-8 + SHA-256 is platform-independent and stable across JVMs; short/similar ids no longer collide via a Java `String.hashCode`-style mix. See `SimRandom.deriveElementSeed` and pinned vectors in `SimRandomTest`.
   - **Cross-engine validation** uses **independent RNGs** (ISPF LXM vs SimPy/Salabim/JaamSim generators) and **distinct replication seeds** (salted), gated by Welch / CI overlap / KS plus analytical queueing — not a shared draw schedule. Same-stream / bit-identical ISPF↔Python CRN is **not** a validation claim (engines do not share a PRNG). ISPF↔ISPF CRN remains in-process via stable element stream ids.
9. **Network state:** each replication clones networks via `SimNetwork.copyFresh()` so segment occupancy never leaks across replications. Dijkstra uses a distance-keyed priority queue (stale entries skipped).
10. **Jobs:** `sim_run` marks `sim_runs.status=RUNNING` when claimed; cancel requested before the engine starts completes as `CANCELLED` without running. Watchdog heartbeats are best-effort (exceptions do not abort the replication). `completeRun` never overwrites an already-`CANCELLED` row with `COMPLETED`/`FAILED`.
11. **External DES engines** (SimPy, Salabim, JaamSim) may appear only under test/CI scripts — never as runtime dependencies of the platform.
12. **Twin live state (no bypass):** the object tree via `SimObjectAccess` / PlatformRef / Object Query / `VariableHistoryService` is the **only** live-state source for production runs (`SimTwinBindingService`). `TreeLiveStateAdapter` is the tree adapter shape. Resolved inputs are audited on `sim_runs.input_snapshot_json` (`adapterId: tree`) — not a parallel engine feed. REST `/twin/map` may accept an object-tree snapshot only as a **thin import into tree variables**, then resolve from the tree; table snapshots and mapping/snapshot-as-engine-channel are rejected.
13. **Results on the platform:** every `sim_run` mirrors status/KPI/forecast onto SIM_MODEL hub variables (`simLastRunStatus`, `simKpiJson`, `simForecastValue`, …) via `SimRunResultMirror`. Opt-in write-back (default off, capped) additionally targets CUSTOM twins / `sim-forecast-v1` MIXIN. Never write DEVICE. Current-time historian values only (no future ts until the store is verified). `sim_*` tables remain storage of record.
14. **Events:** `runCompleted` / `runFailed` / `forecastDeviation` via `EventService.fireAutomation` on the model path (subscribers optional; best-effort if journal off).
15. **No platform bypasses:** sim integration must not call `ObjectManager`/repositories directly, hardwire job types in the scheduler, or use HTTP-to-self for tree state. UI uses object panels; AI uses ObjectTreePort-style tools (`sim_bind_preview`); bundles use `simModels[]`. Acceptance includes a bypass audit (see [platform-integration.md](../sim/platform-integration.md)).

## Consequences

- New catalog type `SIM_MODEL` / folder `SIM_MODELS` under `root.platform.sim-models`.
- Bundle schema grows `simModels[]`; Context Pack regeneration on `main` will pick up schema (feature PRs must not commit regenerated packs).
- Scorecard / docs must call this a **DES MVP subset**, not AnyLogic parity.
- Benchmark target ≥ 1M events/s is aspirational; CI reports measured events/s and host CPU honestly.
- **Э1 acceptance is partial:** analytical §5 gates, NMTP wall-clock SLOs, historical-mode parity, and full legacy nmtp-sim UI are not claimed done. REST starts are **async-only** (`platform_jobs`); `async=false` is rejected. Sim REST/BFF paths require `ObjectAccessService` read/write on the model path.

## Alternatives considered

| Alternative | Rejected because |
|-------------|------------------|
| Embed JaamSim / Salabim | License + impedance with tree/ACL/CEL |
| Keep aggregate PL/pgSQL only (nmtp-sim) | Cannot meet individual entity / movement requirements |
| Industry Java solvers in `ispf-server` | Violates ADR-0001 |

## Related

- [0083-sim-model-v1-format](0083-sim-model-v1-format.md)
- [docs/en/sim/validation-plan.md](../sim/validation-plan.md)
- [docs/en/sim/platform-integration.md](../sim/platform-integration.md)
- [docs/en/sim/api-reference.md](../sim/api-reference.md)
- [0001-app-platform-boundary](0001-app-platform-boundary.md)
- [0047-custom-bpmn-subset-engine](0047-custom-bpmn-subset-engine.md)
