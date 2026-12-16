# NMTP metals export — ISPF Sim DES (Э1)

Declarative `sim-model-v1` for the first industrial target (НМТП / metals export).

## In this repository

| Artifact | Path |
|----------|------|
| DES model JSON (stochastic) | `sim-model.json` |
| DES model JSON (historical table example) | `sim-model-historical.json` |
| Slim library composition (E4, synthetic) | [`nmtp-on-libraries/`](nmtp-on-libraries/) |
| SYNTHETIC assumptions / provenance / ~300 fleet scale | [`synthetic/`](synthetic/) |
| ~300 object-tree equipment twins + treeBindings model (E5) | [`object-tree-fleet/`](object-tree-fleet/) |
| Application bundle skeleton | `bundle.json` |
| Engine | `packages/ispf-plugin-sim` |
| REST | `/api/v1/sim/**` |
| Console editor (JSON + run + zone step) | `apps/web-console` → `SIM_MODEL` tab |

## How to run a model

1. Create/open `root.platform.sim-models.nmtp-metals-export` (or paste `sim-model.json` via Sim editor Save).
2. `POST /api/v1/sim/experiments` with `{ "modelPath": "...", "async": true, "seed": 1 }` and poll `GET /api/v1/sim/runs/{runId}`.
3. Export Excel: `GET /api/v1/sim/runs/{runId}/export.xlsx` (sheets KPI, EntityStats, EntityPassports, ZoneTrace).
4. Zone playback: console steps `entity_stats_json.zoneTrace` (also persisted in DB / Excel).
5. Scenarios: document root `"scenarios": [{id,name,params,seed}, ...]` drives the editor compare list (fallback: base / moreCranes).

## Mapping (Appendix A → blocks)

Rail arrivals + shunt windows → `Source` + `Hold(calendar=shuntWindows)` + `MoveTo`.  
Wagons / trucks / ships → agents with `defaults` (`Wagon`, `Truck`, `Ship`).  
**Wagon kind routing** → stochastic `SelectOutput` assigns gondola/hopper (~55/45); after rail move, `SelectOutput` with CEL `kind == "gondola"` sends wagons to distinct unload zones/delays (shared crews+cranes). Historical table already tags `kind` per row.  
**Shifts** → resources `crews` / `loaders` / `tractors` declare `"calendar": "shifts-2x12"`; flow also uses `Hold(calendar=shifts-2x12)` before crew handoff (belt-and-suspenders if the engine ignores resource calendars).  
**Pre-shift ops** → parallel `Source` agent `CrewShift` every 720 min → medical / briefing / acceptGear / fuel (crews+tractors) → Sink. Per-wagon `crewHandoff` is a short 2 min handoff (not a full 20 min pre-shift per wagon).  
PTO → agent `PtoTractor` + `Custom` (attrs) + `ResourceTask` (priority CEL) + `Transporter` (`trailerCapacity: 3` batches entities and sums tons).  
Stacks / MEGA → `Store` / `Retrieve`.  
Berths / ships / laycan → `Source(Ship)` + `Hold(calendar=laycanWindows)` + multi-seize `Service(berths,cranes,crews)`.  
Weather Markov → `Hold(weather=clear)` gates.  
Historical mode → `Source.mode=historical` + `arrivals: [{t, ...attrs}]` (see `sim-model-historical.json`).

**Customer data:** not available in this repository. Э1 acceptance uses a documented
**SYNTHETIC** 7-day period (`synthetic/ASSUMPTIONS.md`) and a **reconstructed**
1-minute aggregate baseline (`NmtpAggregateBaseline`) — not the customer's
`nm_simulate`. CI gate: |DES−aggregate|/aggregate ≤ 10% on daily loading and ship
dwell (`NmtpSyntheticHistoricalParityTest`). A later check on customer reference
periods is still required and is **not** claimed here. The small
`sim-model-historical.json` table (24 wagons) remains an example only.

**Equipment modeling:** fleets are **resource pools** (default 24 slots across
cranes/tractors/loaders/crews/berths), not named units. Every model number is
catalogued as SYNTHETIC in [`synthetic/PARAMETER-PROVENANCE.md`](synthetic/PARAMETER-PROVENANCE.md).
For a ~300 pool-slot stress profile use the generator in
[`synthetic/EQUIPMENT-SCALE-300.md`](synthetic/EQUIPMENT-SCALE-300.md) — do not
hand-expand ~300 individual units.

## Not ported (honest)

- Original **nmtp-sim** React SPA / ui-pack sources were **not** found in `iot-solutions-ru/ispf` or other owner GitHub repos visible to this agent. In-repo substitute: `SimModelEditorPanel` (validate/run/compare/Excel/zone step).
- Aggregate PL/pgSQL `nm_simulate` is **not** in this repo; CI uses a reconstructed baseline, not the customer function.
- Visual flow editor and 2D/3D animation are **Э2**.
- Live twin connector / ERP adapters are **Э5**.
- Two-host reproducibility cannot be proven inside a single CI/agent VM (same-host ×3 golden hash is gated).
- Resource-level `calendar` binding may land from a parallel engine change; JSON already declares it, and Hold gates cover shift windows today.
