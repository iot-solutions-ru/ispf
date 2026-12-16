# Road / gate template

Truck **`Source` → gate `Service` → `SelectOutput` (weigh vs express) → `MoveTo` segments → `Sink`.**

Weigh traffic uses `gate→weigh→plant`. Express traffic uses the dedicated `g2pExpress` segment (`gate→plant`) — not a Delay that pretends to leave from the weigh node.

Illustrates road-site blocks without embedding customer weighbridge integrations in Java.

Provider macro: `LibRoadGate`.

## Block inventory (DES)

| Block id | Type | Role |
|----------|------|------|
| `truckSrc` | `Source` | Truck arrivals (`dist.truckIa`) |
| `gateSvc` | `Service` | Seize `gates`, `dist.gateCheck` |
| `routePick` | `SelectOutput` | 85% weigh / 15% express |
| `toWeigh` | `MoveTo` | `gate` → `weigh` |
| `weighSvc` | `Service` | `dist.weigh` |
| `expressBypass` | `MoveTo` | `gate` → `plant` via `g2pExpress` |
| `toPlant` | `MoveTo` | `weigh` → `plant` |
| `truckSink` | `Sink` | Departures |

Supporting: pool `gates` (`param.gateLanes`), network `siteRoad`, distributions `truckIa` / `gateCheck` / `weigh`.
