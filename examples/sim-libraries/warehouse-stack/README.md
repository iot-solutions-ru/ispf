# Warehouse stack template

Inbound **`Source` → tonnage `Store` (with `init` seed) → loader `Service` → `Delay` → outbound `Service` → `Sink`.**

`yardStore.capacityTons` binds to `param.maxTons` (compiler resolves `param.*` for Store capacity, same idea as resource pools). Focuses on stack capacity and dual loader passes — still a teaching stencil, not WMS integration.
