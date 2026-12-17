# PTO / crane template

**Unload batch `Source` → crane `Service` → `Transporter` (trailer batch) → `Store` → `Sink`.**

Shows typical stackyard crane + trailer choreography as declarative flow blocks.

Provider macro: `LibPtoCrane`.

## Block inventory (DES)

| Block id | Type | Role |
|----------|------|------|
| `cargoSrc` | `Source` | Batch arrivals (`dist.batchIa`) |
| `craneLift` | `Service` | Seize `cranes`, `dist.lift` |
| `ptoHaul` | `Transporter` | `unload` → `stack`, `trailerCapacity` 2 |
| `stackPut` | `Store` | `openStack` capacity 20000 t |
| `cargoSink` | `Sink` | Departures |

Supporting: pool `cranes` (`param.craneCount`), network `yard`, distributions `batchIa` / `lift`.
