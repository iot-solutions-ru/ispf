> **Language:** Canonical English. Russian edition: [ru/sim/mes-plan-fact-compare-stub.md](../../ru/sim/mes-plan-fact-compare-stub.md).

# MES plan/fact comparison — library stub (E5)

E5 documents a **stub interface** for comparing simulation **forecast KPIs** against **operational fact** rows (MES tables, historian rollups, or ERP extracts). No customer ERP adapter ships in `ispf-plugin-sim`.

## Contract

Java interface: `com.ispf.plugin.sim.twin.mes.PlanFactKpiComparator`

| Type | Role |
|------|------|
| `PlanFactKpiRow` | One KPI id, unit of measure, numeric value |
| `PlanFactCompareSpec` | Relative + absolute tolerance (`defaults()` = 5% relative, **0** absolute — safe for OEE-like fractions) |
| `PlanFactCompareResult` | `OK` or `MISMATCH` plus per-KPI deltas |

Reference implementation: `PlanFactKpiComparator.DefaultStub` — joins on `kpiId` and applies tolerances only. Missing fact keys count as mismatch (`actual`/`delta` = `NaN`).

### DefaultStub limits (foundation)

| Behavior | Honesty |
|----------|---------|
| **`uom` not compared** | `t` vs `kg` still join on `kpiId` only |
| **Duplicate fact KPI ids** | Last row wins when building the fact map |
| **Fact-only KPIs** | Present in fact but absent from forecast → **omitted** from the report |
| **`status` string** | `"OK"` / `"MISMATCH"` strings in this stub (not an enum yet) |

## Intended wiring (not implemented in core)

1. **Forecast side** — aggregate KPIs from `SimResults.kpi()` or experiment estimates after a rolling-horizon window.
2. **Fact side** — SQL/BFF query into tables such as `mes_exec_fact` or line-performance views (application bundles, not core Java).
3. **Compare** — call `compare(forecastRows, factRows, spec)`; surface deltas in hosted MES UI or console reports.

## Example (synthetic)

```java
var comparator = new PlanFactKpiComparator.DefaultStub();
var forecast = List.of(new PlanFactKpiRow("throughput", "m2", 1000.0));
var fact = List.of(new PlanFactKpiRow("throughput", "m2", 980.0));
PlanFactCompareResult r = comparator.compare(forecast, fact, PlanFactCompareSpec.defaults());
// r.status() == "OK" when |delta| within tolerance
```

Unit test: `PlanFactKpiComparatorTest` in `ispf-plugin-sim`.

## Honesty

| Topic | Status |
|-------|--------|
| SAP / 1C / proprietary ERP connectors | **Not claimed** — integrators own adapters |
| Automatic publish of deviations to MES workflows | **Not wired** in this foundation |
| AI agent tools for plan/fact | **Not claimed** — see `docs/en/sim/e5-status.md` |
