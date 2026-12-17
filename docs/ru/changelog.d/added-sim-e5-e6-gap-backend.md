### Добавлено

- Sim Э5 (добивка): режимы коллизий warm-start `CARRY_WINS` / `LIVE_WINS` (`preferLive` / `warmStartCollision`); SPI `LiveStateAdapter` и лабораторный `SyntheticLiveStateAdapter`; проводка REST и agent. Статус: `docs/ru/sim/e5-status.md`.
- Sim Э6 (добивка): `AdaptiveRk4Integrator`; ABM `desCoupling.onStateTransition` через `HybridSdBridge`; `SdCalibration` (траекторный LSQ, отдельно от MLE Э3) и демо-REST с жёсткими лимитами. Скрипты: масштабирование Э3 и golden Э1 на двух хостах (второй хост недоступен — заполнители). Статус: `docs/ru/sim/e6-status.md`.
