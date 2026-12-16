> **Language:** Canonical English. Russian edition: [ru/sim/platform-integration.md](../../ru/sim/platform-integration.md).

# ISPF Sim — platform integration

> **Status:** Stable for Э5 tree twin path. Honest stage limits: [e5-status.md](e5-status.md).

How ISPF Sim plugs into native platform mechanisms. **No bypasses:** live state, ACL, jobs, events, UI, AI tools, and bundles use the same seams as other platform features.

## Mental model

```text
SIM_MODEL (root.platform.sim-models.*)
  modelJson          ← sim-model-v1 document (bindings / population / writeBack / flow)
  runProgress*       ← hub progress during jobs
  simLastRunStatus   ← always mirrored after a run
  simKpiJson / simForecastValue / simLastRunId / simLastResultsHash

CUSTOM twin (from INSTANCE)  ← optional writeBack targets + sim-forecast-v1 MIXIN
DEVICE                       ← drivers / raw telemetry only (never twin host / write-back)

platform_jobs (sim_run) ──► PlatformJobExecutor ──► callForOwnerPath(modelPath)
                         └── SimObjectAccess (tree / history / events)
```

Twin = **CUSTOM** stamped from **INSTANCE**; solution hub = **SINGLETON**. See [application principles](../application-principles.md) and ADR [0060](../decisions/0060-solution-authoring-constraints.md).

## Seams

| Concern | Platform seam | Sim code |
|---------|---------------|----------|
| Tree / ACL / tenant | `SimObjectAccess` (`ispf-server-spi`) | `SimTwinBindingService`, write-back, result mirror, events |
| History aggregates | `VariableHistoryService` via SPI | `historyAggregate` binding sources |
| Object Query / population | `ObjectQueryService` + optional `templateId` | `population[].from` |
| Jobs | `PlatformJobExecutor` | `SimRunJobExecutor`, `SimExperimentDesignJobExecutor` |
| Tenant on background work | `ObjectTreeTenantContext.callForOwnerPath` | Every `sim_run` / experiment design job |
| Member ACL (interactive) | `SimMemberAclFilter` + `callAsMember` | All `/api/v1/sim/**` HTTP; agent twin tools |
| System ACL (jobs) | `VariableAclRequestContext.callAsSystem` | `SimRunJobExecutor`, experiment design jobs |
| Events | `EventService.fireAutomation` | `runCompleted` / `runFailed` / `forecastDeviation` |
| UI | Object editor **Simulation** tab + `SIM_MODEL` specialized editor | Console locales en/ru/de/zh |
| AI | ObjectTreePort-style tools + `sim_bind_preview` | Agent pack |
| Bundles | `simModels[]` in standard `bundle.json` | Bundle applier |

`SimObjectAccessService` may call `ObjectManager` **inside the SPI implementation** (same pattern as `WorkflowObjectAccessService`). Sim services and the `sim_run` function handler must **not** import `ObjectManager`.

**MEMBER vs SYSTEM (ACL):** Interactive `/api/v1/sim/**` requests enter **MEMBER** via `SimMemberAclFilter` (and twin/agent tools also call `callAsMember`), so `requireAuthorized*` / history reads enforce the caller’s variable ACL. Platform jobs enter **SYSTEM** explicitly with `callAsSystem` inside `callForOwnerPath(modelPath)` (WorkflowObjectAccess precedent): they do **not** re-check member ACL from `SecurityContextHolder`. An authenticated `SecurityContextHolder` alone does **not** enable member ACL — forgetting `callAsMember` / the filter would leave SYSTEM open; that is why the filter wraps every sim HTTP path. Job-path hub mirrors use the system write seam; opt-in twin write-back still goes through `SimObjectAccess` under the owner tenant.

**Residual (tracked separately):** a model author who can write the model but not read some tenant variables could still bind those paths and see resolved values in run results. Closing that gap means checking read ACL on each binding path at `saveModelDocument` (already under MEMBER).

## Live state (tree only)

1. At submission the server captures the model document, bound parameters, initial state and population from the tree (SimTwinBindingService). Scenario overrides take precedence.
2. Single runs use sim_runs.input_snapshot_json. Designs and optimizers use inputSnapshot in plan_json. Later edits do not change these inputs. Older queued jobs without a snapshot resolve the tree at startup.
3. `POST /api/v1/sim/twin/map` requires `modelPath`. An optional object-tree `snapshot` is a **thin import** only when `import:true`: each target path is tenant-scoped + write-ACL’d, **DEVICE** targets are refused, values are coerced to the existing variable schema, then bindings resolve from the tree. Table-format snapshots and any `mapping` body are rejected. Without `import:true`, use `/twin/bind-preview` for read-only resolve.
4. `POST /api/v1/sim/twin/rolling-horizon` requires `modelPath` and uses tree bindings every window (with `CARRY_WINS`, warm-start still wins store/resource collisions); caller `mapping`/`snapshot` as an engine channel is rejected.
5. Lab/tests may still use library `LiveStateMapper` / `SyntheticLiveStateAdapter` — not a production parallel channel.

## Results visibility

| Surface | When |
|---------|------|
| Hub vars `simLastRunStatus`, `simKpiJson`, `simForecastValue`, `simLastRunId`, `simLastResultsHash` | **Always** after `sim_run` (`SimRunResultMirror`) |
| Hub `runProgressPct` / `runProgressMessage` | During the job |
| Automation events on the model path | `runCompleted` / `runFailed` (best-effort) |
| Opt-in CUSTOM twin write-back | Only if `writeBack.enabled=true` (never DEVICE) |
| `sim_runs` / `sim_experiments` tables | Storage of record + REST poll |

## No-bypass audit checklist

Grep expectations for acceptance (should be empty or justified):

- No `ObjectManager` imports under `com.ispf.server.sim` or `SimRunFunctionHandler` (SPI only).
- No hardwired `sim_run` / `sim_experiment` switch in `PlatformJobWorkerScheduler`.
- No HTTP client from sim runtime back into ISPF REST for tree/state.
- No engine path that consumes caller JSON snapshots without importing into the tree first.

Justified exceptions: `SimObjectAccessService` and catalog bootstraps (e.g. `SimForecastMixinBootstrap`) that persist MIXIN blueprints — same class of code as other platform bootstraps.

## Related

- [Analyst guide](analyst-guide.md) · [Bundle author guide](bundle-author-guide.md) · [API reference](api-reference.md)
- ADR [0082](../decisions/0082-custom-des-sim-engine.md) · [0083](../decisions/0083-sim-model-v1-format.md)

## Control and publication

Rolling forecasts refresh bound variables before each window with a fixed population. Windows execute sequentially within the HTTP request without waiting for wall time.

Pause, speed and inspection require the owning worker. On another replica running=true, localControl=false and holderId identify where to route the request. Cancellation uses the database.

Set outputs.forecastKpi and outputs.forecastUnit. Without an explicit key the compatibility order is throughput, W, avgWait, departures. Read simForecastMetaJson together with simForecastValue after COMPLETED. Check matching runId and valid=true. Zero with valid=false indicates an absent KPI. PUBLISHING indicates a mirror update in progress.
