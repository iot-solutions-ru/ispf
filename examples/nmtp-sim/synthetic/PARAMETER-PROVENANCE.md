# NMTP DES parameter provenance (SYNTHETIC)

**Label: SYNTHETIC — not customer data.** Every numeric value in
`examples/nmtp-sim/sim-model.json` (and the matching historical twin) is
engineering fiction for CI / teaching. Customer arrival logs, fleet
registers, and `nm_simulate` are **not** in this repository. A later check
on customer reference periods is still required outside this repo.

Companion scale note: [`EQUIPMENT-SCALE-300.md`](EQUIPMENT-SCALE-300.md).  
Synthetic period assumptions: [`ASSUMPTIONS.md`](ASSUMPTIONS.md).

## How to read the table

| Column | Meaning |
|--------|---------|
| **Id** | Stable name (`parameters[].name`, `distributions.*` key, or path into the document) |
| **Where** | Document location |
| **Value** | Default / authored value in `sim-model.json` |
| **Wired?** | Whether the current DES flow actually consumes it |
| **Provenance** | Always `SYNTHETIC` here |
| **Rationale** | Why this number exists (teaching / parity / leftover) |

---

## 1. Named `parameters[]` (run-overridable)

| Id | Where | Value | Wired? | Provenance | Rationale |
|----|-------|-------|--------|------------|-----------|
| `craneCount` | `parameters` → `resources.cranes.capacity` | 4 (range 2–12) | **Yes** — pool capacity | SYNTHETIC | Shared unload/berth crane pool; sized for tiny demo util, not a port register |
| `tractorCount` | `parameters` → `resources.tractors.capacity` | 6 | **Yes** — pool capacity | SYNTHETIC | PTO / mega-haul tractor pool; calendar-bound |
| `loaderCount` | `parameters` → `resources.loaders.capacity` | 4 | **Yes** — pool capacity | SYNTHETIC | Loader pool for megaHaul; scenario `moreCrews` bumps to 6 |
| `crewCount` | `parameters` → `resources.crews.capacity` | 8 | **Yes** — pool capacity | SYNTHETIC | Crew pool shared by handoff / unload / berth / pre-shift; aggregate baseline uses 8 |
| `arrivalMeanMin` | `parameters` | 45 | **Fallback only** — `wagonSrc.interarrival` is the literal `45`; engine uses this only if a Source lacks interarrival | SYNTHETIC | Mirrors the hardcoded wagon IA; kept for experiment overlays / other models |
| `serviceMeanMin` | `parameters` | 35 | **Fallback only** — NMTP delays use `dist.*`; engine uses this when a Service delay is missing | SYNTHETIC | Rough mean of unload triangular (~35–40); leftover from M/M-style templates |
| `truckArrivalMeanMin` | `parameters` | 20 | **No** — `truckSrc.interarrival` is literal `20`; name never read in `ispf-plugin-sim` | SYNTHETIC | Intended truck IA mean; dead param until Sources bind `param.*` or `dist.*` |
| `defaultTons` | `parameters` | 70 | **Partial** — engine default when an entity has no `tons`; Wagon agent default is also 70 | SYNTHETIC | Typical gondola payload fiction; historical synthetic period uses 65+(i%5) instead |
| `berthCount` | `parameters` → `resources.berths.capacity` | 2 (range 1–40) | **Yes** — pool capacity | SYNTHETIC | Berth pool; demo uses 2; ~300 fleet profile scales via overlay |

JSON also carries `source` / `sourceRationale` on each `parameters[]` entry (always `SYNTHETIC`).

---

## 2. Distributions (`distributions.*`)

| Id | Type | Value | Wired in current flow? | Provenance | Rationale |
|----|------|-------|------------------------|------------|-----------|
| `unloadWagon` | triangular | 25 / 35 / 60 | **No** — flow uses `unloadGondola` / `unloadHopper` | SYNTHETIC | Legacy single-unload dist; still in `bundle.json` older embedded flow |
| `gateDelay` | uniform | 5–15 | **Yes** — `kpp` | SYNTHETIC | Gate dwell fiction |
| `weighDelay` | pert | 3 / 5 / 10 | **Yes** — `weigh` | SYNTHETIC | Weighbridge fiction |
| `crossingDelay` | exponential | mean 4 | **Yes** — `cross` | SYNTHETIC | Rail/road crossing wait fiction |
| `preShift` | constant | 2 | **No** in `sim-model.json` (bundle still references it) | SYNTHETIC | Replaced by `handoff` (2 min) + parallel CrewShift medical/briefing/… |
| `craneCycle` | triangular | 8 / 12 / 18 | **Yes** — `berthSvc` | SYNTHETIC | Alongside crane cycle; aggregate uses ~15 min mean |
| `weatherHold` | uniform | 30–120 | **No** — weather gates are binary `Hold(weather=clear)`, not this delay | SYNTHETIC | Placeholder storm hold length; unused until a Delay consumes it |
| `handoff` | constant | 2 | **Yes** — `crewHandoff` | SYNTHETIC | Short per-wagon handoff (not full pre-shift) |
| `medical` | triangular | 5 / 8 / 12 | **Yes** — CrewShift path | SYNTHETIC | Pre-shift medical fiction |
| `briefing` | triangular | 8 / 12 / 18 | **Yes** — CrewShift path | SYNTHETIC | Pre-shift briefing fiction |
| `acceptGear` | uniform | 5–10 | **Yes** — CrewShift path | SYNTHETIC | Gear accept fiction |
| `fuel` | triangular | 10 / 15 / 25 | **Yes** — CrewShift path (crews+tractors) | SYNTHETIC | Fueling fiction |
| `unloadGondola` | triangular | 25 / 35 / 55 | **Yes** — `gondolaUnload` | SYNTHETIC | Dual-unload; aggregate ≈37 min mean across kinds |
| `unloadHopper` | triangular | 30 / 40 / 65 | **Yes** — `hopperUnload` | SYNTHETIC | Slightly slower hopper fiction |

---

## 3. Resource pools + root `population` (equipment abstraction)

| Id | Kind | Capacity (fallback) | Root `population.from` | Calendar | Provenance | Rationale |
|----|------|---------------------|------------------------|----------|------------|-----------|
| `cranes` | `pool` | `param.craneCount` (4) | `root.apps.nmtp.equipment.cranes.*` + `templateId=nmtp-crane-v1` | — | SYNTHETIC | Twins set size when resolved; DES still pool-seize |
| `tractors` | `pool` | `param.tractorCount` (6) | `…equipment.tractors.*` / `nmtp-tractor-v1` | `shifts-2x12` | SYNTHETIC | Terminal tractor twins |
| `loaders` | `pool` | `param.loaderCount` (4) | loaders + reachstackers + forklifts templates | `shifts-2x12` | SYNTHETIC | Multiple population specs share `resourceId=loaders` |
| `crews` | `pool` | `param.crewCount` (8) | personnel templates (грузчики / докеры / стивидоры / тальманы) | `shifts-2x12` | SYNTHETIC | Four personnel blueprints |
| `berths` | `pool` | `param.berthCount` (2) | `…equipment.berths.*` / `nmtp-berth-v1` | — | SYNTHETIC | Berth twins; overlay can still raise param |

Default **fallback** pool-slot total = 4+6+4+8+2 = **24**. Named-unit fixture (~300) + 28 models: [`../object-tree-fleet/`](../object-tree-fleet/).

---

## 4. Time / calendars / weather / init / network / flow literals

| Id | Value | Provenance | Rationale |
|----|-------|------------|-----------|
| `time.unit` | `min` | SYNTHETIC | DES tick language |
| `time.start` | `2026-03-01T08:00:00+03:00` | SYNTHETIC | Arbitrary demo origin (+03 port TZ fiction) |
| `time.horizon` | `1d` | SYNTHETIC | Short smoke horizon; synthetic acceptance uses 7d tables |
| `time.warmup` | `0` | SYNTHETIC | No warmup in demo |
| `time.tickResolutionMs` | `60000` | SYNTHETIC | 1 DES minute per tick |
| `calendars.shifts-2x12` | 2×720 min / 1440 | SYNTHETIC | Idealized 2×12 with no breaks |
| `calendars.shuntWindows` | three 120-min windows / day | SYNTHETIC | Teaching shunt windows |
| `calendars.laycanWindows` | two 48h windows / 7d | SYNTHETIC | Teaching laycan |
| `weather.transition` | 3×3 Markov | SYNTHETIC | Same matrix as aggregate baseline |
| `init.stackW1.tons` | 5000 | SYNTHETIC | Seed stack inventory |
| `init.mega.tons` | 2000 | SYNTHETIC | Seed MEGA inventory |
| `Store stackW1 capacityTons` | 50000 | SYNTHETIC | Soft stack ceiling |
| `Store mega capacityTons` | 80000 | SYNTHETIC | Soft MEGA ceiling |
| `wagonSrc.interarrival` | 45 | SYNTHETIC | Matches `arrivalMeanMin` default; not `param.`-bound |
| `truckSrc.interarrival` | 20 | SYNTHETIC | Matches unused `truckArrivalMeanMin` |
| `shipSrc.interarrival` | 360 | SYNTHETIC | ~4 ships/day fiction |
| `crewShiftSrc.interarrival` | 720 | SYNTHETIC | One CrewShift entity per 12h |
| `megaSrc.interarrival` | 90 | SYNTHETIC | PTO dispatch cadence fiction |
| `megaHaul.delay` | 12 (literal) | SYNTHETIC | Fixed haul delay; not a named dist |
| `kindAssign.probabilities` | 0.55 / 0.45 | SYNTHETIC | Gondola/hopper mix |
| `Transporter.trailerCapacity` | 3 | SYNTHETIC | Batch size fiction |
| `seizeUnits` (unload) | 1 | SYNTHETIC | One crane+crew unit per wagon |
| Network `lengthM` / `speedMps` / segment `capacity` | see model | SYNTHETIC | Schematic yard geometry for poseTrace — **not** surveyed |
| Agent defaults (`Wagon.tons=70`, `Truck.tons=25`, `Ship.tons=5000`, …) | see model | SYNTHETIC | Entity attribute fiction |

---

## 5. Scenario overlays

| Scenario | Params | Provenance | Rationale |
|----------|--------|------------|-----------|
| `base` | `{}` | SYNTHETIC | Defaults |
| `moreCranes` | `craneCount: 8` | SYNTHETIC | Sensitivity demo |
| `moreCrews` | `crewCount: 12`, `loaderCount: 6` | SYNTHETIC | Sensitivity demo |

---

## 6. Dead / legacy vs live (summary)

**Live equipment knobs:** `craneCount`, `tractorCount`, `loaderCount`, `crewCount`, literal `berths=2`.

**Declared but unused in current `sim-model.json` flow:** `truckArrivalMeanMin`; dists `unloadWagon`, `preShift`, `weatherHold`.

**Fallback-only:** `arrivalMeanMin`, `serviceMeanMin`; `defaultTons` only when attrs omit tons.

**Do not treat any of the above as measured NMTP data.**
