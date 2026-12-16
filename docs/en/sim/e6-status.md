# ISPF Sim E6 — system dynamics status (honest)

E6 adds an **optional** system-dynamics path in `ispf-plugin-sim` (`com.ispf.plugin.sim.sd.*`): stocks, flows, algebraic aux, fixed-step Euler **and RK4**, sim-model `systemDynamics` compilation onto `CompiledSimModel`, and **Replication** hybrid integration via `HybridSdBridge`. **Not production-calibrated.**

## Implemented

| Area | What ships |
|------|------------|
| **Schema** | Optional root `systemDynamics` in `sim-model-v1` (`stocks`, `flows`, `aux`, `stepMinutes`, `integrator`, `desCoupling.onSink`). Pure SD may omit `flow[]`. |
| **Compiler** | `SimModelCompiler` → `CompiledSystemDynamics` on `CompiledSimModel`; `newSdModel(params)` / `newModel(params)` builds a fresh mutable `SdModel` with that run's effective parameters. |
| **Stocks & flows** | `Stock`, `Flow`, `SdModel` — net rates, mass sum, ordered `stocksSnapshot()`. Non-finite levels/rates rejected; **no non-negative clamp**. |
| **Aux** | Algebraic `Aux` (declaration order; validator rejects forward refs / cycles); formulas: number / `const` / `proportional` / `linear` / CEL over stocks + **per-run** params. |
| **Integrators** | `SdIntegrator`: `EulerIntegrator` and `Rk4Integrator` (fixed step, truncated last step). |
| **Replication** | Before each DES event: `integrateTo(now/ticksPerMinute)`. On Sink: optional `onSink` deltas through `HybridSdBridge.RecordingStub`. After the loop (unless cancelled): integrate to horizon (pure SD). KPIs `sd.<stockId>`, `entityStats.sd.stocks`. |
| **Example** | `examples/sim-sd/` — hybrid + pure SD; `SimSdCompileTest`. |
| **Tests** | Conservation, growth/decay, RK4 vs Euler, hybrid stub, schema compile/run, validation. |

## Hybrid contract (Replication)

1. Compile `systemDynamics` → `CompiledSystemDynamics`.
2. Each replication: `newModel(effectiveParams)` + `newIntegrator()` + `HybridSdBridge.RecordingStub`.
3. On DES event at tick `now`: `integrator.integrateTo(sd, now / ticksPerMinute)` **before** handling the event.
4. On Sink dispose: if `desCoupling.onSink` is set, `bridge.onDesEvent(simTime, "sink", deltas)` (requires step 3 so times match).
5. After the calendar drains (skipped when cancelled): `integrateTo(horizonMinutes)` so models with no DES events still advance.

## Not claimed / not done

| Topic | Honesty |
|-------|---------|
| **Product requirement** | E6 is **optional**; teams may skip SD entirely. |
| **Calibration** | No reference models, parameter fitting, or industry validation — library math + DES wiring only. |
| **ABM coupling** | Statechart/agent runtimes do not invoke the bridge unless an integrator wires them. |
| **Stiffness / adaptive step** | No adaptive step, implicit solvers, or DAE support. |
| **Non-negative stocks** | Levels may go negative under large steps or oversized outflows; callers clamp if needed. |
| **REST / AI tools** | No new API routes or agent tools for SD. |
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
SdIntegrator integrator = new Rk4Integrator(0.05);
integrator.integrateTo(model, 20.0);

HybridSdBridge bridge = new HybridSdBridge.RecordingStub(model);
integrator.integrateTo(model, 10.0);
bridge.onDesEvent(10.0, "shipment", Map.of("P", -3.0));
```
