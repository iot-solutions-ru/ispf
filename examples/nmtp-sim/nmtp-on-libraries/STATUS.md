# NMTP-on-libraries — element count honesty

Full customer-scale NMTP remains `examples/nmtp-sim/sim-model.json` (**42** flow blocks). Rebuilding that model entirely from `examples/sim-libraries/` stencils would either paste ~37 DES blocks (sum of the six templates) without the NMTP-specific crew/shift/weather/historical paths, or explode past that once those paths are re-added. That full rebuild is **out of scope** for E4.

## What this folder ships

| Artifact | Role |
|----------|------|
| `sim-model.json` | Composed model using `LibNmtpExportSpine` + parallel `LibRoadGate` / `LibBerthShip` (`compact` where noted) |
| This status note | Honest counts and non-claims |

## Counts (measured)

Baseline full NMTP: **42** authored/expanded flow elements.
−40% budget: **≤ 0.6 × 42 = 25** expanded DES blocks after provider expansion.

| Model | Authored `flow[]` elements | After provider expansion (built-in DES blocks) | Ratio vs 42 |
|-------|----------------------------|-----------------------------------------------|-------------|
| `examples/nmtp-sim/sim-model.json` (full) | **42** | 42 (no macros) | 1.00 |
| Six library templates (sum) | **37** (5+8+5+6+6+7) | 37 | 0.88 |
| `nmtp-on-libraries/sim-model.json` (this) | **3** macros | **23** expanded | **0.548** (−45.2%) |

Breakdown of the **23** expanded blocks (compact macros):

| Authored macro | Expanded DES count |
|----------------|--------------------|
| `LibNmtpExportSpine` (rail→pto→stack, compact warehouse) | 4 + 3 + 4 = **11** |
| `LibRoadGate` (`compact: true`) | **6** |
| `LibBerthShip` | **6** |
| **Total** | **23** |

Re-measure after expansion:

```bash
./gradlew :packages:ispf-plugin-sim:test --tests '*NmtpOnLibraries*'
```

The compile test asserts `expanded.size() <= floor(0.6 * 42)` i.e. **≤ 25**, and records the measured size (23).

## Claims / non-claims

- **Claim:** composition reuses library fragment macros (`LibNmtpExportSpine`, `LibRoadGate`, `LibBerthShip`), compiles/runs with Sink departures, and expands to **≤ 60%** of full NMTP **flow element count** via real macro compaction (not a fake number).
- **Comparison scope:** the −40% figure is **authored/expanded block cardinality only**. `compact` drops teaching branches (road express lane, warehouse Delay slack); there is **no KPI / sojourn / historical parity check** against full NMTP.
- **Not claimed:** KPI parity with full NMTP, synthetic historical ≤10% gate, or replacement of `sim-model.json`.
- Pedestrian stencil is intentionally omitted (not part of metals-export spine).
