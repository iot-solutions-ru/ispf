### Добавлено

- ISPF Sim **Э6** (опционально): блок `systemDynamics` в sim-model-v1 → `CompiledSystemDynamics` / `SdModel` на `CompiledSimModel`; `Replication` вызывает `integrateTo(simTime)` вокруг DES-событий с связкой `HybridSdBridge` на Sink; Эйлер + RK4; алгебраические aux; пример `examples/sim-sd/`. Ограничения: `docs/ru/sim/e6-status.md`.
