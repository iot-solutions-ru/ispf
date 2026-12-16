### Added

- Sim Э5 gap: режим коллизий warm-start `CARRY_WINS` / `LIVE_WINS` (`preferLive` / `warmStartCollision`); SPI `LiveStateAdapter` + `SyntheticLiveStateAdapter`; проводка REST/agent. Статус: `docs/ru/sim/e5-status.md`.
- Sim Э6 gap: `AdaptiveRk4Integrator`; ABM `desCoupling.onStateTransition` через `HybridSdBridge`; `SdCalibration` (траекторный LSQ, отдельно от E3 MLE) и опциональный REST. Харнессы E3 scaling / E1 two-host (второй хост недоступен — плейсхолдеры). Статус: `docs/ru/sim/e6-status.md`.
