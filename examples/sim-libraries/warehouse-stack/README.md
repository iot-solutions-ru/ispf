# Warehouse stack template

Inbound **`Source` → tonnage `Store` (with `init` seed) → loader `Service` → `Delay` → outbound `Service` → `Sink`.**

`yardStore.capacityTons` binds to `param.maxTons` (compiler resolves `param.*` for Store capacity, same idea as resource pools). Focuses on stack capacity and dual loader passes — still a teaching stencil, not WMS integration.

Provider macro: `LibWarehouseStack`.

## Block inventory (DES)

| Block id | Type | Role |
|----------|------|------|
| `inboundSrc` | `Source` | Lot arrivals (`dist.inboundIa`) |
| `yardStore` | `Store` | `warehouse`, `capacityTons: param.maxTons` |
| `stackSvc` | `Service` | Seize `loaders`, `dist.stackSvc` |
| `dispatchDelay` | `Delay` | Queue slack (2 min) |
| `dispatchSvc` | `Service` | Seize `loaders`, `dist.dispatchSvc` |
| `lotSink` | `Sink` | Departures |

Supporting: pool `loaders`, init seed `warehouse.tons = 1000`, distributions `inboundIa` / `stackSvc` / `dispatchSvc`.
