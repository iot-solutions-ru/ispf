> **Language:** Canonical English. Russian edition: [ru/sim/bundle-author-guide.md](../../ru/sim/bundle-author-guide.md).

# ISPF Sim — bundle author guide

Ship simulation solutions on the ISPF kernel as **standard application bundles** (`bundle.json`). Industry logic stays in data — never as Java inside `ispf-server` ([ADR-0001](../decisions/0001-app-platform-boundary.md)).

## Bundle section `simModels[]`

Each entry upserts a `SIM_MODEL` and its `modelJson` document:

```json
{
  "simModels": [
    {
      "name": "yard-plan",
      "displayName": "Yard plan",
      "parentPath": "root.platform.sim-models",
      "document": {
        "format": "sim-model-v1",
        "id": "yard-plan",
        "version": "1.0.0",
        "time": { "unit": "min", "horizon": "8h" },
        "parameters": { "craneCount": 4 },
        "resources": [{ "id": "cranes", "capacity": "param.craneCount" }],
        "flow": [ /* … */ ],
        "outputs": { "kpi": ["departures", "avgWait"] },
        "bindings": [
          {
            "toParam": "craneCount",
            "from": "root.apps.yard.hub/craneCount/value"
          }
        ],
        "population": [
          {
            "resourceId": "cranes",
            "from": {
              "sourcePathPattern": "root.apps.yard.units.*",
              "objectTypes": ["CUSTOM"],
              "templateId": "yard-crane-v1"
            }
          }
        ],
        "writeBack": {
          "enabled": false,
          "maxWritesPerRun": 32,
          "targets": []
        }
      }
    }
  ]
}
```

- `parentPath` defaults to `root.platform.sim-models`.
- Unknown root fields in the document are **errors** (schema + ADR-0083).
- Validate with the platform bundle/validate path before deploy; console save expands macros then validates.

## Twin objects in the same bundle

| Role | Object type | Notes |
|------|-------------|--------|
| Solution / sim hub | `SINGLETON` | Orchestration, BFF `sim_run` function |
| Per-unit digital twin | `CUSTOM` from `INSTANCE` | Holds twin logic / optional `sim-forecast-v1` MIXIN |
| Telemetry | `DEVICE` children | Drivers only — never population host or write-back target |

Population `from.objectTypes` should list twin hosts (`CUSTOM`, …), not `DEVICE`. Optional `templateId` filters INSTANCE/blueprint identity.

## Starting runs from a solution

- REST: `POST /api/v1/sim/experiments` with `modelPath` (async job).
- BFF: invoke hub function `sim_run` / `simRun` with `{ "modelPath": "…" }` (`async=false` rejected).
- Jobs execute as the model owner via `callForOwnerPath`.

## Opt-in forecast write-back

Set `writeBack.enabled=true` and list CUSTOM (or SIM_MODEL) `targets`. Apply MIXIN `sim-forecast-v1` on those twins for `simKpiJson` / `simForecastValue` (history) / run id / results hash. Mixin write-back always refreshes `simForecastValue` (writes `0` when the selected forecast KPI is missing or non-finite) so a prior run’s forecast cannot stick beside a new run id — same rule as the hub mirror. Hub mirrors on the SIM_MODEL are written **regardless** of `writeBack`.

## Examples

| Path | Purpose |
|------|---------|
| `examples/nmtp-sim/` | SYNTHETIC NMTP metals export model + docs |
| `examples/nmtp-sim/object-tree-fleet/` | ~300-unit INSTANCE/CUSTOM population fleet |
| `examples/sim-libraries/` | E4 library macros / marketplace lab fixture |

Honesty labels for SYNTHETIC inputs: keep provenance files with the example; do not claim customer data.

## Related

- Schema: `packages/ispf-plugin-sim/src/main/resources/schema/sim-model-v1.schema.json`
- [Platform integration](platform-integration.md) · [API reference](api-reference.md) · ADR [0083](../decisions/0083-sim-model-v1-format.md)
- General bundles: [Solution developer guide](../solution-developer-guide.md)
