> **Language:** Canonical English. Russian edition: [ru/sim/e6-status.md](../../ru/sim/e6-status.md).

# ISPF Sim E6 — system dynamics status (honest)

E6 adds an **optional** system-dynamics path in `ispf-plugin-sim` (`com.ispf.plugin.sim.sd.*`): stocks, flows, algebraic aux, fixed-step Euler / RK4, **adaptive RK4** (step-doubling), sim-model `systemDynamics` compilation onto `CompiledSimModel`, and **Replication** hybrid integration via `HybridSdBridge` (Sink + ABM statechart). **Not production-calibrated.**

## Implemented

| Area | What ships |
|------|------------|
| **Schema** | Optional root `systemDynamics` in `sim-model-v1` (`stocks`, `flows`, `aux`, `stepMinutes`, `integrator`, optional adaptive tols, `desCoupling.onSink` / `onStateTransition`). Pure SD may omit `flow[]`. |
| **Compiler** | `SimModelCompiler` → `CompiledSystemDynamics` on `CompiledSimModel`; `newSdModel(params)` / `newModel(params)` builds a fresh mutable `SdModel` with that run's effective parameters. |
| **Stocks & flows** | `Stock`, `Flow`, `SdModel` — net rates, mass sum, ordered `stocksSnapshot()`. Non-finite levels/rates rejected; **no non-negative clamp**. |
| **Aux** | Algebraic `Aux` (declaration order; validator rejects forward refs / cycles); formulas: number / `const` / `proportional` / `linear` / CEL over stocks + **per-run** params. |
| **Integrators** | `SdIntegrator`: `EulerIntegrator`, `Rk4Integrator` (fixed step), `AdaptiveRk4Integrator` (step-doubling; `stepMinutes` = max step). |
| **Replication** | Before each DES event: `integrateTo(now/ticksPerMinute)`. On Sink: optional `onSink` deltas. On statechart transition: optional `onStateTransition` deltas via `HybridSdBridge`. After the loop (unless cancelled): integrate to horizon (pure SD). KPIs `sd.<stockId>`, `entityStats.sd.stocks`. |
| **ABM auto-coupling** | `desCoupling.onStateTransition` → `HybridSdBridge.onDesEvent(..., "stateTransition", …)` from `Replication` attach/deliver paths. **v1 applies the same deltas on every successful transition of any agent** — no agentType / from→to filter yet. |
| **SD calibration** | `SdCalibration` — trajectory LSQ / coordinate golden-section fit (library). **Distinct** from E3 `CalibrationApi` (distribution MLE). Demo REST `POST /api/v1/sim/experiments/sd-calibration` fits only `dP/dt=k·P` with hard caps (series ≤500, rounds ≤8, iters ≤40, step ≥1e-3, ≤50k RK4 steps/eval); rejects `modelPath` and multi-param bodies. |
| **Example** | `examples/sim-sd/` — hybrid + pure SD; `SimSdCompileTest`, `SimSdAbmCouplingTest`. |
| **Tests** | Conservation, growth/decay, RK4 vs Euler, adaptive vs fixed RK4 on smooth ODE, hybrid Sink + statechart coupling, schema compile/run, `SdCalibrationTest`. |

## Hybrid contract (Replication)

1. Compile `systemDynamics` → `CompiledSystemDynamics`.
2. Each replication: `newModel(effectiveParams)` + `newIntegrator()` + `HybridSdBridge.RecordingStub`.
3. On DES event at tick `now`: `integrator.integrateTo(sd, now / ticksPerMinute)` **before** handling the event.
4. On Sink dispose: if `desCoupling.onSink` is set, `bridge.onDesEvent(simTime, "sink", deltas)`.
5. On **any** successful ABM/statechart transition (any agent, any from→to): if `desCoupling.onStateTransition` is set, `bridge.onDesEvent(simTime, "stateTransition", deltas)`. Per-transition filters are deferred.
6. After the calendar drains (skipped when cancelled): `integrateTo(horizonMinutes)` so models with no DES events still advance.

## Not claimed / not done

| Topic | Honesty |
|-------|---------|
| **Product requirement** | E6 is **optional**; teams may skip SD entirely. |
| **Industry calibration** | `SdCalibration` is lab LSQ on synthetic/reference series — not certified plant models. |
| **Stiffness / DAE** | Adaptive RK4 is explicit step-doubling only; no implicit / DAE solvers. |
| **Non-negative stocks** | Levels may go negative under large steps or oversized outflows; callers clamp if needed. |
| **JaamSim** | Not used. |

## Related

- E5 digital twin: `docs/en/sim/e5-status.md`
- E4 libraries: `docs/en/sim/e4-status.md`
- DES engine: `com.ispf.plugin.sim.engine.Replication`
- Example: `examples/sim-sd/`

## Library-first usage

```java
SdModel model = new SdModel(
    List.of(new Stock("P", 100.0)),
    List.of(new Flow("growth", null, "P", m -> 0.1 * m.level("P"))));
SdIntegrator integrator = new AdaptiveRk4Integrator(0.5);
integrator.integrateTo(model, 20.0);

HybridSdBridge bridge = new HybridSdBridge.RecordingStub(model);
integrator.integrateTo(model, 10.0);
bridge.onDesEvent(10.0, "stateTransition", Map.of("P", -1.0));

SdCalibration.CalibrationResult fit = SdCalibration.fit(request); // trajectory LSQ
```
