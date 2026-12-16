# ISPF Sim industry libraries (E4 foundation)

These folders are **starter `sim-model-v1` templates** for common logistics patterns (rail, road, cranes, stacks, berths, pedestrians). They ship as **data** under `examples/sim-libraries/` — not as proprietary NMTP (or other customer) logic baked into `ispf-server`.

| Folder | Intent |
|--------|--------|
| [`rail/`](rail/) | Wagon arrivals, calendar shunt window, `MoveTo` on a yard network |
| [`road/`](road/) | Truck gate / weigh / crossing with `SelectOutput` routing |
| [`pto-crane/`](pto-crane/) | Crane `Service`, `Transporter` haul, `Store` stacking |
| [`warehouse-stack/`](warehouse-stack/) | Inbound `Store`, stack capacity, outbound dispatch |
| [`berth-ship/`](berth-ship/) | Vessel laycan `Hold`, berth pool, ship loading path |
| [`pedestrian/`](pedestrian/) | Walker `MoveTo` + `Match` (`batchSize` 2) at a choke point |

Each library includes:

- `README.md` — scope and blocks used
- `sim-model.json` — minimal compiling model (short horizon in CI)
- `symbols/*.svg` — placeholder diagram glyphs (not a certified P&ID library)

**Marketplace packaging (sketch):** see [`marketplace-pack/bundle.json`](marketplace-pack/bundle.json) for how a future listing could deploy `simModels[]` into `root.platform.sim-models`.

Honest limits: `docs/en/sim/e4-status.md`.
