# Pedestrian / walkway template

Dual walker **`Source` streams → `MoveTo` → `Match` (`batchSize` 2 pairing) → turnstile `Service` → `MoveTo` → `Sink`.**

`Match` here is count-based batching of two walkers at the choke — not typed A+B rendezvous. Illustrates people-flow primitives at a coarse DES level — not a certified crowd-safety model.

Provider macro: `LibPedestrianChoke`.

## Block inventory (DES)

| Block id | Type | Role |
|----------|------|------|
| `entryA` | `Source` | Walker stream A (`dist.walkIa`) |
| `entryB` | `Source` | Walker stream B |
| `walkIn` | `MoveTo` | `entry` → `merge` |
| `chokeMerge` | `Match` | `batchSize` 2 |
| `turnstile` | `Service` | `dist.scan` |
| `walkOut` | `MoveTo` | `merge` → `exit` |
| `walkerSink` | `Sink` | Departures |

Supporting: network `walkway`, distributions `walkIa` / `scan`. Tick resolution is 1000 ms in the stencil JSON.
