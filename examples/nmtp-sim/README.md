# NMTP metals export — ISPF Sim DES (Э1)

Declarative `sim-model-v1` for the first industrial target (НМТП / metals export).

## In this repository

| Artifact | Path |
|----------|------|
| DES model JSON (stochastic) | `sim-model.json` |
| DES model JSON (historical table example) | `sim-model-historical.json` |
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
PTO → agent `PtoTractor` + `Custom` (attrs) + `ResourceTask` (priority CEL) + `Transporter` (`trailerCapacity: 3` retained; batching when the engine implements it).  
Stacks / MEGA → `Store` / `Retrieve`.  
Berths / ships / laycan → `Source(Ship)` + `Hold(calendar=laycanWindows)` + multi-seize `Service(berths,cranes,crews)`.  
Weather Markov → `Hold(weather=clear)` gates.  
Historical mode → `Source.mode=historical` + `arrivals: [{t, ...attrs}]` (see `sim-model-historical.json`).

**Customer data:** synthetic historical table is an in-repo example. Calibration / parity against the customer's real arrival logs and prior SPA remains with the customer — those sources were not available in this repository. Tests may compare synthetic daily tons magnitudes; **customer aggregate parity is NOT claimed**.

## Not ported (honest)

- Original **nmtp-sim** React SPA / ui-pack sources were **not** found in `iot-solutions-ru/ispf` or other owner GitHub repos visible to this agent. In-repo substitute: `SimModelEditorPanel` (validate/run/compare/Excel/zone step).
- Aggregate PL/pgSQL `nm_simulate` and its 39-parameter UI parity are **not** reimplemented pixel-for-pixel.
- Visual flow editor and 2D/3D animation are **Э2**.
- Live twin connector / ERP adapters are **Э5**.
- Two-host reproducibility cannot be proven inside a single CI/agent VM (same-host ×3 golden hash is gated).
- Resource-level `calendar` binding may land from a parallel engine change; JSON already declares it, and Hold gates cover shift windows today.
