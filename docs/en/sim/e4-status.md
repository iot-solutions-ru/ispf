# ISPF Sim E4 — industry libraries status (honest)

E4 ships **industry template libraries**, a **`SimBlockProvider` SPI**, a **marketplace packager** that inlines all six templates, and a **slim NMTP-on-libraries** composition. No new industry logic ships as Java inside `ispf-server` (provider macros live in `ispf-plugin-sim`).

## Implemented

| Area | What ships |
|------|------------|
| **Template folders** | `rail/`, `road/`, `pto-crane/`, `warehouse-stack/`, `berth-ship/`, `pedestrian/` — README with DES block inventory, `sim-model.json`, placeholder `symbols/`. |
| **`SimBlockProvider` SPI** | `ServiceLoader` interface in `ispf-plugin-sim`; `SimModelCompiler` expands unknown `flow[].block` types before validate/compile. |
| **Demo provider** | `DemoLibraryMacroProvider` — `LibRailShunt`, `LibRoadGate`, `LibPtoCrane`, `LibWarehouseStack`, `LibBerthShip`, `LibPedestrianChoke` (wrap/enrich library stencils; `seedSource: false` for chaining). |
| **Marketplace packager** | `tools/sim-libraries/package_marketplace_bundle.py` + Gradle `packageSimLibraryMarketplaceBundle` / `checkSimLibraryMarketplaceBundle` — **all six** templates inlined into `marketplace-pack/bundle.json`. |
| **Install path** | Bundle deploy works for the artifact. Marketplace one-click still needs listing + platform wiring (`installPath: bundle-deploy`). |
| **CI compile gate** | `SimLibraryTemplatesCompileTest`, `SimBlockProviderTest`, `NmtpOnLibrariesCompileTest`. |
| **NMTP-on-libraries** | `examples/nmtp-sim/nmtp-on-libraries/` — slim macro composition + `STATUS.md` element-count honesty (not a full NMTP rebuild). |

## Not claimed / not done

| Topic | Honesty |
|-------|---------|
| **Certified domain packs** | Templates remain **teaching stencils**, not validated engineering libraries or regulatory models. |
| **Marketplace one-click** | Listing slug is reserved; **one-click install of this pack is not wired** — use bundle deploy. |
| **Symbol libraries** | SVG files are placeholders, not a synchronized P&ID / SCADA symbol standard. |
| **Full NMTP rebuild** | Customer-scale model stays at `examples/nmtp-sim/sim-model.json` (42 blocks). Slim composition does **not** claim KPI/historical parity. |
| **Console UX** | No “pick industry template” wizard; files are repo + API first. |
| **JaamSim** | Out of scope for E4 library work. |

## Related

- E3 experiments: `docs/en/sim/e3-status.md`
- Bundle `simModels[]`: `packages/ispf-server/src/main/resources/schema/bundle.schema.json`
- NMTP example: `examples/nmtp-sim/` · slim: `examples/nmtp-sim/nmtp-on-libraries/`
