> **Язык:** Русское издание. Канонический английский: [en/sim/e6-status.md](../../en/sim/e6-status.md).

# ISPF Sim Э6 — system dynamics (честно)

Э6 добавляет **опциональный** путь system dynamics в `ispf-plugin-sim` (`com.ispf.plugin.sim.sd.*`): stocks, flows, алгебраические aux, фиксированные Euler / RK4, **adaptive RK4** (step-doubling), компиляция `systemDynamics` в `CompiledSimModel`, гибрид через `HybridSdBridge` (Sink + ABM statechart). **Не** производственная калибровка отрасли.

## Реализовано

| Область | Содержимое |
|---------|------------|
| **Схема** | Опциональный `systemDynamics` в sim-model-v1; `desCoupling.onSink` / `onStateTransition`; integrator `euler`\|`rk4`\|`adaptive-rk4`. |
| **Интеграторы** | `EulerIntegrator`, `Rk4Integrator`, `AdaptiveRk4Integrator`. |
| **Replication** | `integrateTo` перед DES-событием; deltas на Sink и на statechart transition; догон до горизонта. |
| **ABM coupling** | `onStateTransition` → `HybridSdBridge` на **каждый** успешный переход любого агента (фильтра agentType / from→to пока нет). |
| **SD calibration** | `SdCalibration` — траекторный LSQ (отдельно от E3 MLE). Демо-REST `POST .../experiments/sd-calibration` только `dP/dt=k·P` с жёсткими лимитами; `modelPath` и несколько параметров → 400. |
| **Тесты** | Conservation, RK4/Euler, adaptive vs fixed, Sink + statechart coupling, `SdCalibrationTest`. |

## Не заявлено

| Тема | Честность |
|------|-----------|
| Отраслевая калибровка | Лабораторный LSQ, не сертифицированные plant-модели. |
| Жёсткие / DAE | Только явный adaptive RK4. |
| JaamSim | Не используется. |

## См. также

- `docs/en/sim/e6-status.md`
- Э5: `docs/ru/sim/e5-status.md`
