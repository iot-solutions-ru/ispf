### Added

- ISPF Sim **E6** (optional): `systemDynamics` in sim-model-v1 → `CompiledSystemDynamics` / `SdModel` on `CompiledSimModel`; `Replication` calls `integrateTo(simTime)` around DES events with `HybridSdBridge` Sink coupling; Euler + RK4; algebraic aux; example `examples/sim-sd/`. Honest scope: `docs/en/sim/e6-status.md`.
