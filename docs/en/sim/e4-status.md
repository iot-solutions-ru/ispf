> **Language:** Canonical English. Russian edition: [ru/sim/e4-status.md](../../ru/sim/e4-status.md).

# ISPF Sim E4 — industry libraries status (honest)

E4 ships **industry template libraries**, a **`SimBlockProvider` SPI**, a **marketplace packager** that inlines all six templates, a **local catalog fixture** for one-click lab install, a **−40% NMTP-on-libraries** composition, and a **3D asset pack skeleton**. No new industry logic ships as Java inside `ispf-server` (provider macros live in `ispf-plugin-sim`).

## Implemented

| Area | What ships |
|------|------------|
| **Template folders** | `rail/`, `road/`, `pto-crane/`, `warehouse-stack/`, `berth-ship/`, `pedestrian/` — README with DES block inventory, `sim-model.json`, placeholder `symbols/`. |
| **`SimBlockProvider` SPI** | `ServiceLoader` interface in `ispf-plugin-sim`; `SimModelCompiler` expands unknown `flow[].block` types before validate/compile. |
| **Demo provider** | `DemoLibraryMacroProvider` — `LibRailShunt`, `LibRoadGate`, `LibPtoCrane`, `LibWarehouseStack`, `LibBerthShip`, `LibPedestrianChoke`, `LibNmtpExportSpine`; `compact: true` drops teaching-only branches; `seedSource: false` for chaining. |
| **Marketplace packager** | `tools/sim-libraries/package_marketplace_bundle.py` + Gradle `packageSimLibraryMarketplaceBundle` / `checkSimLibraryMarketplaceBundle` — **all six** templates inlined into `marketplace-pack/bundle.json` + `listing.manifest.json`. |
| **Local one-click install** | Fixture `examples/sim-libraries/local-catalog/` — set `ISPF_MARKETPLACE_LOCAL_DIR` then `GET/POST /api/v1/marketplace/bundles/ispf-sim-library-templates/install`. Harness: `SimLibraryMarketplaceLocalInstallTest`. |
| **Console path** | **System → Solutions** (Solution catalog). Marketplace block uses the configured remote host; lab install uses the local fixture above. |
| **CI compile gate** | `SimLibraryTemplatesCompileTest`, `SimBlockProviderTest`, `NmtpOnLibrariesCompileTest`. |
| **NMTP-on-libraries** | `examples/nmtp-sim/nmtp-on-libraries/` — `LibNmtpExportSpine` + compact road + berth; **measured expanded = 23** (≤ 0.6 × 42 = 25; ratio **0.548**, −45.2%). Comparison is **flow element count only** — not KPI parity (`compact` drops teaching branches). |
| **3D asset pack skeleton** | `examples/sim-libraries/asset-pack-3d/` — `pack.manifest.json` + `models/cube.gltf`; `SimViewer3D.loadGltf` optional GLTFLoader path (`certified: false`). |

## Not claimed / not done

| Topic | Honesty |
|-------|---------|
| **Certified domain packs** | Templates remain **teaching stencils**, not validated engineering libraries or regulatory models. |
| **Remote marketplace publish** | Listing slug `ispf-sim-library-templates` is reserved; **publishing to a live marketplace host needs human credentials**. Local/file catalog fixture proves the install API path. |
| **Symbol libraries** | SVG files are placeholders, not a synchronized P&ID / SCADA symbol standard. |
| **Full NMTP rebuild** | Customer-scale model stays at `examples/nmtp-sim/sim-model.json` (42 blocks). Slim composition does **not** claim KPI/historical parity. |
| **NMTP INSTANCE fleet** | `examples/nmtp-sim/object-tree-fleet/` — SYNTHETIC ~300 CUSTOM twins (20+ INSTANCE templates + personnel), population-bound model. Not certified field data. |
| **Certified 3D packs** | Cube glTF is a loader smoke asset only — not plant art or a marketplace 3D listing. |
| **Console UX** | No “pick industry template” wizard; files are repo + API first. |
| **JaamSim** | Out of scope for E4 library work. |

## Related

- E3 experiments: `docs/en/sim/e3-status.md`
- Bundle `simModels[]`: `packages/ispf-server/src/main/resources/schema/bundle.schema.json`
- NMTP example: `examples/nmtp-sim/` · composition: `examples/nmtp-sim/nmtp-on-libraries/`
- Local catalog: `examples/sim-libraries/local-catalog/`
- 3D skeleton: `examples/sim-libraries/asset-pack-3d/`
