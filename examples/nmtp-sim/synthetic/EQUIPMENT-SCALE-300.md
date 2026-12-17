# NMTP equipment modeling and ~300 scale

## Verdict

Two honest paths exist for “~300 equipment” — both **SYNTHETIC**:

| Path | What it is | Where |
|------|------------|-------|
| **A. Pool-slot overlay** | Raise `param.*` capacities so sum ≈ 300 (no named units) | This note + `generate_fleet_scale.py` |
| **B. Population twins** | ~300 INSTANCE→CUSTOM twins (20+ models + personnel) bound via root `population[]` + Object Query `from` / `templateId` | [`../object-tree-fleet/`](../object-tree-fleet/) |

The DES engine still seizes **pool-shaped** resources (no per-unit `crane-017` seize yet). Path B sets capacity from matched twin counts via `SimPopulationExpander`; `capacity: "param.*"` stays the CI fallback when population is unresolved.

Provenance for every number: [`PARAMETER-PROVENANCE.md`](PARAMETER-PROVENANCE.md) (all **SYNTHETIC**).

---

## How equipment is modeled today

| Layer | What exists | What does **not** exist |
|-------|-------------|-------------------------|
| Schema / JSON | `resources[]` `"kind": "pool"` + `capacity`; root `population[]` with OQ `from` / `templateId` | Per-unit seize by serial / MTBF state machines |
| Object tree | INSTANCE→CUSTOM twins under `root.apps.nmtp` (~300, 28 models, 4 personnel roles) | Customer fleet register |
| Engine | `ResourcePool` — anonymous slots; seize/release by pool id + unit count | Individual unit calendars / pose |
| Flow | `Service` / `ResourceTask` / `Transporter` seize pools (`cranes`, `crews`, …) | Seize `crane-017` |
| Agents | Wagons, trucks, ships, PTO tractors, CrewShift **entities** | Fleet equipment as DES agents |
| Viz (E2) | Entity `poseTrace` on network nodes | Per-crane 3D assets tied to pool slots |

Default capacities (demo):

| Pool | Default | Notes |
|------|---------|-------|
| `cranes` | 4 (`param.craneCount`) | Shared unload + berth |
| `tractors` | 6 | Shift calendar |
| `loaders` | 4 | Shift calendar |
| `crews` | 8 | Shift calendar; shared with CrewShift drain |
| `berths` | 2 (`param.berthCount`) | Parameterized for fleet-scale overlays |
| **Sum** | **24** | “Equipment slots” under the pool abstraction |

Flow cardinality is separate: **42** authored DES blocks (`nmtp-on-libraries/STATUS.md`). Scaling fleets does **not** require 300 flow blocks.

Honesty anchors: README (SYNTHETIC acceptance), `ASSUMPTIONS.md`, `docs/en/sim/e1-acceptance-status.md`. Customer fleet registers are not in-repo.

---

## What “~300 equipment” means here

| Interpretation | Meaning | Fit |
|----------------|---------|-----|
| **A. Pool-slot budget ≈ 300** | Sum of pool capacities ≈ 300 (≈12.5× the demo 24) | **Fits today** — overlay / params |
| **B. ~300 named INSTANCE twins** | Object-tree units + root `population[]` OQ `from` | **Shipped as SYNTHETIC fixture** — DES still pool-seize |
| **C. Per-unit seize / MTBF** | Seize `crane-017`, individual calendars | **Not claimed** — needs engine + flow work |
| **D. ~300 flow / topology elements** | Expand network or duplicate unload lines | Different question |

**Recommendation:** use **B** when teaching digital-twin binding; use **A** for capacity-only stress without deploying the tree.

Suggested SYNTHETIC allocation (sum = 300), proportional to today’s 4:6:4:8:2 mix (± rounding):

| Pool | Demo | ×12.5 | Proposed ~300 profile |
|------|------|-------|------------------------|
| `cranes` | 4 | 50 | 50 |
| `tractors` | 6 | 75 | 75 |
| `loaders` | 4 | 50 | 50 |
| `crews` | 8 | 100 | 100 |
| `berths` | 2 | 25 | 25 |
| **Sum** | 24 | 300 | **300** |

Also parameterize `berths` as `param.berthCount` (libraries already do) so the generator does not need a special case.

**Caveats at this scale (honest):**

- Network segment capacities stay tiny (1–3); yard geometry becomes the bottleneck long before 300 slots are busy.
- Arrival rates stay demo-scale unless the generator also scales Sources / historical tables.
- Utilization KPIs (`util.cranes`, …) will look near-idle unless demand is scaled with fleet.
- Synthetic historical ≤10% gate (`NmtpSyntheticHistoricalParityTest`) must keep using the **demo** capacities unless the aggregate baseline is regenerated for the new profile.

---

## Rejected: expand to ~300 individual units in JSON

Hand-writing or codegen of ~300 `"kind":"pool","capacity":1` resources (or agent-per-crane) is the wrong first step:

1. Engine util / seize semantics are **pool**-shaped (`ResourcePool`).
2. Flow already seizes shared pools; per-unit seize needs routing, affinity, and failure logic that NMTP does not claim.
3. E2 poseTrace animates **entities**, not pool slots.
4. Maintenance cost of a 300-row resource list with no behavioral gain.

Park individual units until a twin use-case needs per-asset attrs (then: capacity-1 pools **or** ABM equipment agents — separate ADR).

---

## Concrete in-repo approach (generator)

### Layout

```
examples/nmtp-sim/
  sim-model.json                 # canonical demo (unchanged defaults)
  synthetic/
    ASSUMPTIONS.md
    PARAMETER-PROVENANCE.md      # every param SYNTHETIC + rationale
    EQUIPMENT-SCALE-300.md       # this note
    generate_fleet_scale.py      # deterministic generator
    fleet-scale-300.overlay.json # checked-in example output (optional regenerate)
```

### Generator contract

`generate_fleet_scale.py`:

1. **Inputs**
   - `--target-slots 300` (default)
   - `--base` path to `sim-model.json`
   - optional `--mix crane:tractor:loader:crew:berth` (default `4:6:4:8:2`)
2. **Outputs** (write under `synthetic/`)
   - `fleet-scale-<N>.overlay.json`:
     ```json
     {
       "label": "SYNTHETIC",
       "targetSlots": 300,
       "params": {
         "craneCount": 50,
         "tractorCount": 75,
         "loaderCount": 50,
         "crewCount": 100,
         "berthCount": 25
       },
       "modelPatches": {
         "resources.berths.capacity": "param.berthCount"
       },
       "scenario": {
         "id": "fleetScale300",
         "name": "fleetScale300",
         "params": { "...": "..." },
         "seed": 1
       }
     }
     ```
3. **Does not** rewrite the 42-block flow or claim KPI parity.
4. **Optional second mode** `--also-scale-demand --factor 12.5` writes a companion note of suggested Source interarrival divisors (still SYNTHETIC); default off so acceptance stays stable.

### Model one-liner (before first ~300 run)

In `sim-model.json` / historical twin:

- Add `berthCount` to `parameters` (default 2).
- Set `berths.capacity` to `"param.berthCount"`.
- Append scenario `fleetScale300` from the overlay (or keep overlay external for experiments).

### CI / honesty

| Claim | Status |
|-------|--------|
| Demo model remains 24-slot SYNTHETIC | Keep |
| Overlay sums to target slots | Generator asserts `sum(params)=target` |
| Historical ≤10% gate | Still demo capacities + `ASSUMPTIONS.md` period |
| Customer 300-unit register | **Not claimed** |
| Per-unit identity | **Not claimed** |

### Implementation order

1. Provenance table (done: `PARAMETER-PROVENANCE.md`).
2. This scale note + generator script + example overlay.
3. Patch `berthCount` into the live model when someone first runs the scale profile in CI.
4. Only if product needs asset-level downtime: design individual-unit resources / ABM (out of this slice).

---

## Parameter inventory pointer

Full list with wiring and SYNTHETIC rationales: [`PARAMETER-PROVENANCE.md`](PARAMETER-PROVENANCE.md).

Quick count from `sim-model.json`:

- **8** named `parameters[]`
- **14** distributions
- **5** resource pools
- Plus time, calendars, weather, init, network segment attrs, flow literals, agent defaults, and 3 scenarios
