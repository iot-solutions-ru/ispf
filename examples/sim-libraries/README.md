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

**SPI:** `SimBlockProvider` + shipped `DemoLibraryMacroProvider` expand the `Lib*` macros above into built-in DES blocks at compile time (`ServiceLoader`).

**Marketplace packaging:** [`marketplace-pack/`](marketplace-pack/) — packager inlines all six JSON files into `bundle.json`. One-click marketplace install still needs platform listing wiring; see that README.

**NMTP composition (slim):** [`../nmtp-sim/nmtp-on-libraries/`](../nmtp-sim/nmtp-on-libraries/) — synthetic macro composition with element-count honesty in `STATUS.md`.

Honest limits: `docs/en/sim/e4-status.md`.
