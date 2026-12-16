# Rail yard template (`sim-model-v1`)

Minimal pattern: **wagon `Source` → calendar `Hold` (shunt window) → `MoveTo` on a yard network → shunter `Service` → `Sink`.**

Parameters: `shunterCount` (pool `shunters`). Zones tag `rail` for future zone KPIs.

This is a **generic library stencil**, not a certified rail operations pack and not NMTP metals-export logic (see `examples/nmtp-sim/` for a separate customer-scale example).

Provider macro: `LibRailShunt` (`DemoLibraryMacroProvider`).

## Block inventory (DES)

| Block id | Type | Role |
|----------|------|------|
| `wagonSrc` | `Source` | Wagon arrivals (`dist.wagonIa`) |
| `shuntHold` | `Hold` | Calendar gate `shuntWindow` |
| `yardMove` | `MoveTo` | Network `yard` (`railIn` → `unload`) |
| `coupleSvc` | `Service` | Seize `shunters`, `dist.couple` |
| `wagonSink` | `Sink` | Departures |

Supporting: resource pool `shunters`, calendar `shuntWindow`, network `yard`, distributions `wagonIa` / `couple`.

Symbols under `symbols/` are SVG placeholders for console / external IDE diagrams.
