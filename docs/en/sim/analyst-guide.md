> **Language:** Canonical English. Russian edition: [ru/sim/analyst-guide.md](../../ru/sim/analyst-guide.md).

# ISPF Sim — analyst guide

How to run and inspect simulations from the Web Console without writing Java.

## Prerequisites

- ISPF running (source: API `:8080` + console `:5173`; portable/container: console on `:8080`). Sign in as a user with **write** on the model path to start runs.
- A `SIM_MODEL` under `root.platform.sim-models.*` (or install an example bundle such as `examples/nmtp-sim`).

## Open a model

1. In Explorer, open `root.platform.sim-models.<name>`.
2. The specialized **sim-model editor** opens (JSON / Flow / Twin / Run / Experiments).
3. On any CUSTOM / INSTANCE twin host, the inspector **Simulation** tab shows twin context; for `SIM_MODEL` it can open the model editor.

## Twin tab (bindings & population)

On **Twin**:

- **Bindings** map live tree variables (or query/history aggregates) into model `parameters` / `init` stores. Pick an object path, then a variable name. Structured sources (`historyAggregate`, `queryAggregate`) are preserved — edit them in JSON if the picker shows a structured-source hint.
- **Population** fills resources / agents from an Object Query (`sourcePathPattern`, `objectTypes`, optional `templateId`). Prefer `CUSTOM` / `INSTANCE` / `SINGLETON` / `FOLDER`. **DEVICE is not a twin host** and is not offered in the type list.

Preview against the live tree: REST `POST /api/v1/sim/twin/bind-preview` with `modelPath` (or agent tool `sim_bind_preview`).

## Start a run

1. **Run** tab → enqueue a job (or use Experiments for Monte Carlo / sensitivity / CRN / optimizer).
2. Starting a run requires **write** ACL on the model. Progress appears on hub variables (`runProgressPct`, `runProgressMessage`) and over `/ws/objects`.
3. When complete, read hub mirrors: `simLastRunStatus`, `simKpiJson`, `simForecastValue`, `simLastRunId`, `simLastResultsHash`. Full row detail remains on `GET /api/v1/sim/runs/{runId}`.

Cancel via the run/job control APIs (cooperative cancel + job `CANCELLED`).

## What you should *not* expect

- Pasting a table JSON snapshot as a substitute for live tree state (rejected). Object-tree snapshots only import into variables, then the tree is the source.
- Write-back onto DEVICE nodes (always refused).
- Single-PC / bundled-JRE packaging docs in this track (handled separately by the owner).

## Next

- Author a solution: [Bundle author guide](bundle-author-guide.md)
- Integration rules: [Platform integration](platform-integration.md)
- REST detail: [API reference](api-reference.md)
- Stage honesty: [e5-status.md](e5-status.md)
