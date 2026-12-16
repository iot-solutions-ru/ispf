# NMTP object-tree equipment twins (SYNTHETIC)

Per-unit equipment as **ISPF object-tree digital twins** (~300 `CUSTOM` nodes), bound into the DES model via `treeBindings` (ADR-0084).

**Not customer data.** Every parameter carries `source: SYNTHETIC`.

## Layout

| Path | Role |
|------|------|
| `units-300.json` | Manifest of 300 units (paths, pool, SYNTHETIC attrs) |
| `bundle.json` | Application-bundle style object list + tree-bound `simModels[]` |
| `sim-model-tree-bound.json` | Standalone `sim-model-v1` with `treeBindings.resources` |
| `generate_tree_fleet.py` | Regenerates the three artifacts (mix sum = 300) |

Parent folder: `root.platform.nmtp-fleet.{cranes,tractors,loaders,crews,berths}` plus `…results` for aggregate write-back.

## How binding works

1. `ObjectTreeLiveStateAdapter` matches `CUSTOM` children under each pool folder (ACL-filtered).
2. `TreeBindingExpander` sets each resource pool `capacity` to the matched unit count.
3. DES seize/release stays **pool**-shaped — twins set capacity + metadata / write-back; they do **not** seize `crane-017` individually yet.
4. `treeBindings.writeBack.enabled` defaults **false**. Opt-in writes KPI / per-unit `forecastUtil` after permission checks.

## Install / test

- Integration: `NmtpObjectTreeFleetIntegrationTest` creates a scaled subset (or full 300 via property), runs `SimTwinService.bindAndRun`, asserts per-pool unit counts and optional write-back.
- Variables (`source`, `ratedTons`, `simUtil`, `forecastUtil`) are created by the test helper — `BundleObject` has no nested variables field.

## Related

- Pool-slot overlay (capacity-only): `../synthetic/EQUIPMENT-SCALE-300.md`
- ADR: `docs/en/decisions/0084-object-tree-sim-twin-binding.md`
- E5 status: `docs/en/sim/e5-status.md`
