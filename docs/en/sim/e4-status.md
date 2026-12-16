# ISPF Sim E4 — industry libraries status (honest)

E4 adds **template libraries** under `examples/sim-libraries/` — declarative `sim-model-v1` JSON (and optional SVG symbol stubs), optionally wrapped in a **bundle skeleton** for future marketplace packaging. No new industry logic ships as Java inside `ispf-server`.

## Implemented in this foundation

| Area | What ships |
|------|------------|
| **Template folders** | `rail/`, `road/`, `pto-crane/`, `warehouse-stack/`, `berth-ship/`, `pedestrian/` — each with README, `sim-model.json`, placeholder `symbols/`. |
| **Packaging sketch** | `examples/sim-libraries/marketplace-pack/bundle.json` — **draft** skeleton: `simModels[]` (rail only inlined) + `objects` SIM_MODEL slots + metadata listing sibling templates. |
| **CI compile gate** | `SimLibraryTemplatesCompileTest` validates via `SimModelValidator`, compiles every template via `SimModelCompiler`, and asserts Sink departures > 0 (short horizon). |
| **NMTP boundary** | Customer-scale NMTP remains in `examples/nmtp-sim/` as data; **no claim** that NMTP is rebuilt on these stencils. |

## Not claimed / not done

| Topic | Honesty |
|-------|---------|
| **Certified domain packs** | Templates are **teaching stencils**, not validated engineering libraries or regulatory models. |
| **Marketplace install** | Listing metadata is illustrative; **one-click marketplace install of library packs is not wired** in this PR. |
| **Symbol libraries** | SVG files are placeholders, not a synchronized P&ID / SCADA symbol standard. |
| **Auto-generated bundles** | No tool merges all six JSON files into a single marketplace artifact yet (rail only inlined in skeleton). |
| **Console UX** | No “pick industry template” wizard; files are repo + API first. |

## Related

- E3 experiments: `docs/en/sim/e3-status.md`
- Bundle `simModels[]`: `packages/ispf-server/src/main/resources/schema/bundle.schema.json`
- NMTP example (separate): `examples/nmtp-sim/`
