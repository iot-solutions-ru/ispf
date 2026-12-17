# NMTP population fleet twins (SYNTHETIC)

Per-unit equipment and personnel as **ISPF INSTANCE → CUSTOM** digital twins
(~300 objects, **28** manufacturer/model codes), bound into the DES model via the
sim-model-v1 **root** `population` section (Object Query `from` + `templateId`).

**Not customer data.** Every twin carries `source: SYNTHETIC`.

## Layout

| Path | Role |
|------|------|
| `generate_population_fleet.py` | Regenerates the artifacts below |
| `units-300.json` | Manifest (paths, models, personnel roles, pool counts) |
| `bundle.json` | INSTANCE blueprints + objects + population-bound `simModels[]` |
| `sim-model-population.json` | Standalone slim `sim-model-v1` with root `population[]` |

Parent tree: `root.apps.nmtp.{equipment,personnel}.*`

## INSTANCE templates (not DEVICE)

| Blueprint | Role |
|-----------|------|
| `nmtp-crane-v1` | Crane class twin |
| `nmtp-tractor-v1` | Terminal tractor |
| `nmtp-loader-v1` | Wheel loader |
| `nmtp-reachstacker-v1` | Reach stacker (contributes to `loaders`) |
| `nmtp-forklift-v1` | Forklift (contributes to `loaders`) |
| `nmtp-berth-v1` | Berth / quay |
| `nmtp-personnel-gruzchik-v1` | грузчики |
| `nmtp-personnel-docker-meh-v1` | докеры-механизаторы |
| `nmtp-personnel-stevedore-v1` | стивидоры |
| `nmtp-personnel-talman-v1` | тальманы |
| `nmtp-fleet-hub-v1` | SINGLETON orchestration hub |

## Root `population` binding (ADR-0083)

```json
"population": [{
  "resourceId": "cranes",
  "from": {
    "sourcePathPattern": "root.apps.nmtp.equipment.cranes.*",
    "objectTypes": ["CUSTOM"],
    "templateId": "nmtp-crane-v1"
  },
  "attrsFromVariables": { "source": "source" },
  "capacityPerObject": 1
}]
```

- `resources[]` stay **`kind: pool`** with `capacity: "param.*"` as the **CI fallback** when population is not resolved.
- `SimPopulationExpander` sets capacity from matched unit counts when the tree is present.
- DES seize/release stays pool-shaped — twins set population size; they do not seize `crane-017` individually yet.
- The capacity-only overlay (`../synthetic/fleet-scale-300.overlay.json`) remains valid as a stress profile without named units.

Default contribution of this fixture (sum = 300):

| Resource | Units |
|----------|------:|
| `cranes` | 50 |
| `tractors` | 55 |
| `loaders` (+ RS + FL) | 70 |
| `crews` (all personnel) | 100 |
| `berths` | 25 |

## Regenerate

```bash
python3 generate_population_fleet.py --write
```

## Related

- Pool-slot overlay: [`../synthetic/EQUIPMENT-SCALE-300.md`](../synthetic/EQUIPMENT-SCALE-300.md)
- Provenance: [`../synthetic/PARAMETER-PROVENANCE.md`](../synthetic/PARAMETER-PROVENANCE.md)
- ADR-0083 population section; Object Query `templateId`: `docs/en/decisions/0044-object-query.md`
