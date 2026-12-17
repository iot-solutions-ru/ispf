# ADR-0083: sim-model-v1 declarative format

## Status

**Accepted** (amended 2026-12-16) — bindings / population / writeBack sections added.

## Context

ISPF Sim needs a strict, AI-friendly, versioned model document stored on `SIM_MODEL` objects and shipped in application bundles. Same design pressure as `workflow-v1` / `mimic-v1` and ADR-0060 authoring errors.

## Decision

1. **Format id:** `"format": "sim-model-v1"`. SemVer of a concrete model is `"version"`.
2. **Schema:** JSON Schema at `packages/ispf-plugin-sim/src/main/resources/schema/sim-model-v1.schema.json` (also copied/referenced for MCP later as `contextpack://sim-model-schema`). **Unknown root fields remain errors**; allowed twin sections are `bindings`, `population`, `writeBack` (plus MVP sections below).
3. **Validation errors:** `{ "code", "path", "hint", "docRef" }` (ADR-0060 style).
4. **Sections (MVP):** `time`, `parameters`, `inputs`, `distributions`, `resources`, `agents`, `networks`, `calendars`, `flow` (blocks + links), `init`, `outputs`.
5. **`bindings`:** array of `{ toParam?|toInit?, from }` where `from` is a PlatformRef string, or `{ kind: platformRef|queryAggregate|historyAggregate, … }`. Resolves run params / init from the live tree, Object Query aggregates, or `VariableHistoryService` aggregates (via server `SimTwinBindingService`).
6. **`population`:** object or array of `{ resourceId?|agentType?, from: ObjectQueryFromSpec, idFrom?, attrsFromVariables?, capacityPerObject? }`. Generates per-unit agents / resource capacities from an Object Query; **stable unit id = object path**. Object Query supports optional **`templateId`** (INSTANCE/blueprint filter) in addition to CEL `filter` / `objectTypes`. DEVICE nodes are skipped for twin population.
7. **`writeBack`:** `{ enabled: false by default, maxWritesPerRun?, targets[] }` — opt-in KPI/forecast write onto CUSTOM twins / `sim-forecast-v1` MIXIN vars. Never DEVICE. Independent of write-back, every completed/failed `sim_run` always mirrors status/KPI onto the **SIM_MODEL hub** variables (`simLastRunStatus`, `simKpiJson`, `simForecastValue`, …).
8. **Expressions:** CEL strings; compiled once by `SimModelCompiler` using `ExpressionEngine`.
9. **Storage:** object variable `modelJson` (string) on `SIM_MODEL`; bundle `simModels[]` upserts objects + document. `simModels[].parentPath` is honoured (default `root.platform.sim-models`).
10. **Model fingerprint:** `modelSha256` is SHA-256 of **canonical JSON** of the validated document (sorted object keys). It is not a content-address of an opaque blob alone — document edits change the hash even when id/version stay put.
11. **Init:** `init.map` entries like `{ "target": "stackW1.tons", "value": 5000 }` seed store levels at replication start; run-time `initState` (including binding-resolved values) overrides compiled init.
12. **Resource capacity params:** `resources[].capacity: "param.craneCount"` binds capacity to a named parameter (overridable per run); legacy `{id}Count` param names remain as a fallback. Population may set capacity from matched unit counts.
13. **Format migrations:** ship with the engine when `sim-model-v2` appears; current engine is v1-only.

## Non-goals

- Full AnyLogic block parity.
- Automatic future-timestamped historian forecasts (write-back uses current-time values until the store is verified for future ts).
- Cross-tenant population (Object Query + ACL remain tenant-scoped).

## Amendment (2026-12-17) — units, zones, calendars, batch timeout

Still `sim-model-v1`. New optional fields (unknown ones were already allowed inside resources, flow blocks, calendars, and weather):

- `resources[].units[]`: named members (`id`, `model`, `type`, `x`, `y`, `node`, `shift`, `crew`, `attachmentCapacity`, `attachments`). Capacity still caps how many of the first units are active. Pools without `units` stay anonymous.
- `weather.zones`: per-zone Markov chains. A top-level `states` array remains one legacy zone on the `weather` RNG stream. Blocks may set `weatherZone` / `weatherArea`.
- Calendars may set `repeat.count` (`param.*` or a number) and `repeat.length`, and windows may set `shift` plus `startParam` / `endParam` with an offset. A run rebuilds those calendars from the effective parameters.
- `batchTimeoutMinutes` on Batch/Transporter flushes a partial batch. `batchPerUnit: true` seizes one unit first and batches up to that unit's `attachmentCapacity`.
- Source `interarrival: "param.<name>"` reads the mean from the run parameters.
- Rolling-horizon windows start at `startOffsetMinutes` and, when warm-start is on, carry `inProcess` entities.

## Related

- [0082-custom-des-sim-engine](0082-custom-des-sim-engine.md)
- Schema: `packages/ispf-plugin-sim/src/main/resources/schema/sim-model-v1.schema.json`
