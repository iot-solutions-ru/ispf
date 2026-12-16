# NMTP metals export — ISPF Sim DES (Э1)

Declarative `sim-model-v1` for the first industrial target (НМТП / metals export).

## In this repository

| Artifact | Path |
|----------|------|
| DES model JSON | `sim-model.json` |
| Application bundle skeleton | `bundle.json` |
| Engine | `packages/ispf-plugin-sim` |
| REST | `/api/v1/sim/**` |
| Console editor (JSON + run) | `apps/web-console` → `SIM_MODEL` tab |

## How to run a model

1. Create/open `root.platform.sim-models.nmtp-metals-export` (or paste `sim-model.json` via Sim editor Save).
2. `POST /api/v1/sim/experiments` with `{ "modelPath": "...", "async": false, "seed": 1 }`.
3. Export Excel: `GET /api/v1/sim/runs/{runId}/export.xlsx`.
4. Zone playback: use `results.zoneTrace` from the sync response (enter/create/sink by zone).

## Mapping (Appendix A → blocks)

Rail arrivals + shunt windows → `Source` + `Hold(calendar=shuntWindows)` + `MoveTo`.  
Wagons → agent `Wagon` + `Service(cranes)` + `Store`.  
Trucks → KPP / weigh / crossing delays + `MoveTo`.  
Tractors with trailers → `Transporter` (`trailerCapacity` up to 3).  
Crews / pre-shift → `Service(crews)` + `preShift` delay.  
Stacks / MEGA → `Store` / `Retrieve`.  
Berths / ships / laycan → `Source(Ship)` + `Hold(shifts)` + `Service(berths)`.  
Weather Markov is declared in the model document (runtime chain helper exists in the engine; full weather gating of all areas is **partial**).

## Not ported (honest)

- Original **nmtp-sim** React SPA / ui-pack sources were **not** found in `iot-solutions-ru/ispf` or other owner GitHub repos visible to this agent.
- Aggregate PL/pgSQL `nm_simulate` and its 39-parameter UI parity (scenario compare screens, historical calibration UI) are **not** reimplemented pixel-for-pixel.
- Multi-resource `seize: [cranes, loaders]` in one step is reduced to the **first** resource in Э1 (all-or-nothing multi-pool seize is a follow-up).
- Visual flow editor and 2D/3D animation are **Э2**.
- Live twin connector / ERP adapters are **Э5**.
