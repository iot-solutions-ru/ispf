# Pedestrian / walkway template

Dual walker **`Source` streams → `MoveTo` → `Match` (`batchSize` 2 pairing) → turnstile `Service` → `MoveTo` → `Sink`.**

`Match` here is count-based batching of two walkers at the choke — not typed A+B rendezvous. Illustrates people-flow primitives at a coarse DES level — not a certified crowd-safety model.
