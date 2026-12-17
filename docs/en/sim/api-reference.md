> **Language:** Canonical English. Russian edition: [ru/sim/api-reference.md](../../ru/sim/api-reference.md).

# ISPF Sim — REST, function, and event reference

Auth required unless noted. Paths under `/api/v1/sim/**` are tenant-canonicalized; ACL is enforced on `modelPath` (read vs write as listed).

## Models

| Method | Path | ACL | Notes |
|--------|------|-----|--------|
| GET | `/api/v1/sim/models/{path}` | read | Returns `modelJson` document |
| PUT | `/api/v1/sim/models/{path}` | write | Validate (expand macros) then save |
| POST | `/api/v1/sim/models` | write on sim-models root | Create `SIM_MODEL` |
| POST | `/api/v1/sim/models/validate` | authenticated | Validate document without save |

## Runs & experiments

| Method | Path | ACL | Notes |
|--------|------|-----|--------|
| POST | `/api/v1/sim/experiments` | **write** | Queue `sim_run`. Optional `horizonMinutes` (0 < n ≤ 366 days) and `timeOriginMinutes` (>=0). `async=false` → 400 |
| POST | `/api/v1/sim/import/tabular` | authenticated | CSV (`text`) or XLSX (`base64`). Optional `filename`, `sheet`, caller-supplied `rename`. No industry schema |
| GET | `/api/v1/sim/runs/{runId}` | read on model | Status, KPI, snapshot metadata |
| POST | `/api/v1/sim/runs/{runId}/cancel` | write | Cooperative cancel |
| POST | `/api/v1/sim/experiments/design` | write | Monte Carlo / sensitivity / CRN / optimizer (`sim_experiment` job) |
| GET | `/api/v1/sim/experiments/{experimentId}` | read | Design status / results |
| POST | `/api/v1/sim/experiments/sd-calibration` | authenticated | E6 trajectory LSQ demo (hard sync caps) |

Job types: `sim_run`, `sim_experiment` via **`PlatformJobExecutor`** (not a scheduler hardcode).

## Twin

| Method | Path | ACL | Notes |
|--------|------|-----|--------|
| POST | `/api/v1/sim/twin/bind-preview` | read | Resolve `bindings` / `population` from the **tree** |
| POST | `/api/v1/sim/twin/map` | read (write if importing) | Requires `modelPath`. Optional object-tree `snapshot` + `import:true` = thin import (tenant/ACL per path, no DEVICE), then resolve. `mapping` / table snapshots rejected |
| POST | `/api/v1/sim/twin/rolling-horizon` | write | Requires `modelPath`; live inputs from tree bindings. `mapping`/`snapshot` engine channel rejected |
| POST | `/api/v1/sim/twin/plan-fact` | read | MES plan/fact KPI stub compare |

## Hub function (BFF)

`POST /api/v1/bff/invoke` on a SINGLETON/INSTANCE hub with function `sim_run` or `simRun`:

```json
{ "modelPath": "root.platform.sim-models.demo", "params": { "craneCount": 4 }, "seed": 1 }
```

Requires **write** on the canonical model path. Queues a platform job (`async=false` rejected).

## Automation events (on the SIM_MODEL path)

| Event | When | Payload fields (schema `simRunEvent`) |
|-------|------|----------------------------------------|
| `runCompleted` | Successful `sim_run` | `runId`, `status`, `resultsHash`, `kpiJson` |
| `runFailed` | Failed `sim_run` | `runId`, `status`, `error` |
| `forecastDeviation` | Caller/plan-fact path when wired | `runId`, `status`, detail |

Best-effort if the event journal is off. Subscribe via normal automation / workflow triggers.

## Agent tools

| Tool | Role |
|------|------|
| `sim_bind_preview` | Tree bind/population preview (`modelPath` required) |
| `sim_map_live_state` | Same contract as `/twin/map` (tree + optional thin import) |
| `sim_run_rolling_horizon` | Same contract as `/twin/rolling-horizon` |
| `sim_compare_plan_fact` | Plan/fact stub |

## Hub variables (always present on SIM_MODEL structure)

| Variable | Meaning |
|----------|---------|
| `modelJson` | Authoring document |
| `runProgressPct` / `runProgressMessage` | Live job progress |
| `simLastRunStatus` | `COMPLETED` / `FAILED` / … |
| `simKpiJson` | Last KPI map (JSON string) |
| `simForecastValue` | Primary forecast scalar |
| `simLastRunId` / `simLastResultsHash` | Last run identity |

## Related

- [Platform integration](platform-integration.md) · [Analyst guide](analyst-guide.md) · [e5-status.md](e5-status.md)
