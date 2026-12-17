# ISPF Sim industry libraries (E4)

These folders are **starter `sim-model-v1` templates** for common logistics patterns (rail, road, cranes, stacks, berths, pedestrians). They ship as **data** under `examples/sim-libraries/` — not as proprietary NMTP (or other customer) logic baked into `ispf-server`.

| Folder | Intent | Provider macro |
|--------|--------|----------------|
| [`rail/`](rail/) | Wagon arrivals, calendar shunt window, `MoveTo` on a yard network | `LibRailShunt` |
| [`road/`](road/) | Truck gate / weigh / crossing with `SelectOutput` routing | `LibRoadGate` |
| [`pto-crane/`](pto-crane/) | Crane `Service`, `Transporter` haul, `Store` stacking | `LibPtoCrane` |
| [`warehouse-stack/`](warehouse-stack/) | Inbound `Store`, stack capacity, outbound dispatch | `LibWarehouseStack` |
| [`berth-ship/`](berth-ship/) | Vessel laycan `Hold`, berth pool, ship loading path | `LibBerthShip` |
| [`pedestrian/`](pedestrian/) | Walker `MoveTo` + `Match` (`batchSize` 2) at a choke point | `LibPedestrianChoke` |

Each library includes:

- `README.md` — scope and **DES block inventory**
- `sim-model.json` — minimal compiling model (short horizon in CI)
- `symbols/*.svg` — placeholder diagram glyphs (not a certified P&ID library)

**SPI:** `SimBlockProvider` + shipped `DemoLibraryMacroProvider` expand the `Lib*` macros above (plus composition macro `LibNmtpExportSpine`) into built-in DES blocks at compile time (`ServiceLoader`). Expansion is **single-level** (macros must emit built-ins). Set `compact: true` to drop teaching-only branches.

**Shared `ensure*` merges:** when several identical macros appear in one model, `SimBlockCompileContext.ensureParameter` / `ensureResource` / `ensureDistribution` / `ensureCalendar` / `ensureNetwork` keep the first declaration of each name/id and skip duplicates — they do not overwrite. Use distinct resource/param names per instance if capacities must differ.

**Marketplace packaging:** [`marketplace-pack/`](marketplace-pack/) — packager inlines all six JSON files into `bundle.json` + `listing.manifest.json`. **Local one-click:** [`local-catalog/`](local-catalog/) — set `ISPF_MARKETPLACE_LOCAL_DIR` and `POST /api/v1/marketplace/bundles/ispf-sim-library-templates/install`. Console: **System → Solutions**. Remote publish still needs human credentials.

**3D asset pack skeleton:** [`asset-pack-3d/`](asset-pack-3d/) — `pack.manifest.json` + minimal `cube.gltf` for optional `SimViewer3D.loadGltf` (not certified).

**NMTP composition:** [`../nmtp-sim/nmtp-on-libraries/`](../nmtp-sim/nmtp-on-libraries/) — macro composition with measured −40% element budget in `STATUS.md`.

Honest limits: `docs/en/sim/e4-status.md`.
