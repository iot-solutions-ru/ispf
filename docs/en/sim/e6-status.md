# ISPF Sim E6 — system dynamics status (honest)

E6 adds an **optional** system-dynamics foundation in `ispf-plugin-sim` (`com.ispf.plugin.sim.sd.*`): stocks, flows, fixed-step Euler integration, and a **documented** hybrid hook for DES/ABM. **Not production-calibrated** and **not wired** into `Replication` or sim-model JSON in this slice.

## Implemented in this foundation

| Area | What ships |
|------|------------|
| **Stocks & flows** | `Stock`, `Flow`, `SdModel` — net rates, mass sum helper for conservation checks. |
| **Integrator** | `EulerIntegrator` — fixed step forward Euler to a target model time (minutes). |
| **Hybrid hook** | `HybridSdBridge` + `RecordingStub` — DES events apply instantaneous stock deltas between integration segments. |
| **Tests** | `EulerIntegratorTest` — two-stock conservation, exponential growth/decay vs analytic, hybrid stub. |

## Not claimed / not done

| Topic | Honesty |
|-------|---------|
| **Product requirement** | E6 is **optional** in the product roadmap; teams may skip SD entirely. |
| **Calibration** | No reference models, parameter fitting, or industry validation — **library math only**. |
| **Replication** | `Replication` does **not** call `SdModel` or `HybridSdBridge`; hybrid DES+SD is design-only here. |
| **ABM coupling** | Statechart/agent runtimes do not invoke the bridge; integrators wire that explicitly. |
| **Higher-order solvers** | Only explicit Euler; no RK4, stiffness handling, or adaptive step. |
| **sim-model schema** | No `systemDynamics` block in `sim-model-v1`; models are plain Java. |
| **REST / AI tools** | No new API routes or agent tools for SD. |

## Related

- E5 digital twin: `docs/en/sim/e5-status.md`
- E4 libraries: `docs/en/sim/e4-status.md`
- DES engine: `com.ispf.plugin.sim.engine.Replication`

## Library-first usage

```java
SdModel model = new SdModel(
    List.of(new Stock("P", 100.0)),
  List.of(new Flow("growth", null, "P", m -> 0.1 * m.level("P"))));
EulerIntegrator integrator = new EulerIntegrator(0.05);
integrator.integrateTo(model, 20.0);

HybridSdBridge bridge = new HybridSdBridge.RecordingStub(model);
integrator.integrateTo(model, 10.0);
bridge.onDesEvent(10.0, "shipment", Map.of("P", -3.0));
```