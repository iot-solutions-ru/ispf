# NMTP-on-libraries (slim, synthetic) — element count honesty

Full customer-scale NMTP remains `examples/nmtp-sim/sim-model.json` (**42** flow blocks). Rebuilding that model entirely from `examples/sim-libraries/` stencils would either paste ~37 DES blocks (sum of the six templates) without the NMTP-specific crew/shift/weather/historical paths, or explode past that once those paths are re-added. That full rebuild is **out of scope** for E4.

## What this folder ships

| Artifact | Role |
|----------|------|
| `sim-model.json` | Slim composed model using `Lib*` macros (`SimBlockProvider` / `DemoLibraryMacroProvider`) |
| This status note | Honest counts and non-claims |

## Counts (measured)

| Model | Authored `flow[]` elements | After provider expansion (built-in DES blocks) |
|-------|----------------------------|-----------------------------------------------|
| `examples/nmtp-sim/sim-model.json` (full) | **42** | 42 (no macros) |
| Six library templates (sum) | **37** (5+8+5+6+6+7) | 37 |
| `nmtp-on-libraries/sim-model.json` (this) | **5** macros | **~26** expanded blocks (rail→pto→stack chain + parallel road + berth) |

Re-measure after expansion:

```bash
# from repo root, or via SimBlockProviderTest / NmtpOnLibrariesCompileTest
./gradlew :packages:ispf-plugin-sim:test --tests '*NmtpOnLibraries*'
```

## Claims / non-claims

- **Claim:** teaching composition that reuses library fragment macros and compiles/runs with Sink departures.
- **Not claimed:** KPI parity with full NMTP, synthetic historical ≤10% gate, or replacement of `sim-model.json`.
- Pedestrian stencil is intentionally omitted (not part of metals-export spine).
