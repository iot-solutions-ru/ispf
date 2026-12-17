# Berth / ship template

**Vessel `Source` → laycan `Hold` → pilot `MoveTo` → berth `Service` → `Transporter` sailing leg → `Sink`.**

Marine cadence without port authority or AIS adapters in server code.

Provider macro: `LibBerthShip`.

## Block inventory (DES)

| Block id | Type | Role |
|----------|------|------|
| `vesselSrc` | `Source` | Vessel arrivals (constant / short IA for CI) |
| `laycanHold` | `Hold` | Calendar `laycan` |
| `pilotIn` | `MoveTo` | `anchorage` → `berth` |
| `berthSvc` | `Service` | Seize `berths`, `dist.loading` |
| `sailOut` | `Transporter` | `berth` → `openSea` |
| `vesselSink` | `Sink` | Departures |

Supporting: pool `berths` (`param.berthCount`), calendar `laycan`, network `channel`, distributions `vesselIa` / `loading`.
