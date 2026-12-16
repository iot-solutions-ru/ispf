# ISPF Sim Э6 — статус system dynamics (честно)

Э6 добавляет **опциональный** путь system dynamics в `ispf-plugin-sim` (`com.ispf.plugin.sim.sd.*`): запасы, потоки, алгебраические aux, фиксированный шаг Эйлера **и RK4**, компиляция `systemDynamics` в sim-model на `CompiledSimModel` и гибрид в **Replication** через `HybridSdBridge`. **Без промышленной калибровки.**

## Реализовано

| Область | Что есть |
|---------|----------|
| **Схема** | Опциональный корень `systemDynamics` в `sim-model-v1` (`stocks`, `flows`, `aux`, `stepMinutes`, `integrator`, `desCoupling.onSink`). Чистый SD может без `flow[]`. |
| **Компилятор** | `SimModelCompiler` → `CompiledSystemDynamics` на `CompiledSimModel`; `newSdModel(params)` / `newModel(params)` — свежий `SdModel` с параметрами прогона. |
| **Stocks & flows** | `Stock`, `Flow`, `SdModel` — net rate, сумма уровней, упорядоченный `stocksSnapshot()`. Нечисловые уровни/скорости отклоняются; **без** clamp ≥0. |
| **Aux** | Алгебраический `Aux` (порядок объявления; валидатор ловит forward-ссылки / циклы); формулы: число / `const` / `proportional` / `linear` / CEL по stocks + **параметрам прогона**. |
| **Интеграторы** | `SdIntegrator`: `EulerIntegrator` и `Rk4Integrator` (фиксированный шаг, усечённый последний). |
| **Replication** | Перед DES-событием: `integrateTo(now/ticksPerMinute)`. На Sink: опциональные дельты `onSink` через `HybridSdBridge.RecordingStub`. После цикла (если не отменено): до горизонта (чистый SD). KPI `sd.<stockId>`, `entityStats.sd.stocks`. |
| **Пример** | `examples/sim-sd/` — гибрид + чистый SD; `SimSdCompileTest`. |
| **Тесты** | Conservация, рост/спад, RK4 vs Эйлер, hybrid stub, compile/run, валидация. |

## Контракт гибрида (Replication)

1. Компиляция `systemDynamics` → `CompiledSystemDynamics`.
2. На репликацию: `newModel(effectiveParams)` + `newIntegrator()` + `HybridSdBridge.RecordingStub`.
3. На DES-событие в тике `now`: `integrator.integrateTo(sd, now / ticksPerMinute)` **до** обработки события.
4. На Sink: если задан `desCoupling.onSink` — `bridge.onDesEvent(simTime, "sink", deltas)` (шаг 3 выравнивает время).
5. После опустошения календаря (пропуск при отмене): `integrateTo(horizonMinutes)` — модели без DES тоже идут вперёд.

## Не заявлено / не сделано

| Тема | Честно |
|------|--------|
| **Продуктовое требование** | Э6 **опционален**; SD можно не использовать. |
| **Калибровка** | Нет эталонных моделей и отраслевой валидации — только математика библиотеки + проводка DES. |
| **Связка с ABM** | Statechart/агенты не зовут мост сами. |
| **Жёсткость / адаптивный шаг** | Нет адаптивного шага, неявных схем, DAE. |
| **Неотрицательные запасы** | Уровень может уйти в минус; clamp на стороне вызывающего. |
| **REST / AI tools** | Новых маршрутов и agent tools нет. |
| **JaamSim** | Не используется. |

## Связанное

- Э5 digital twin: `docs/ru/sim/e5-status.md`
- Э4 libraries: `docs/ru/sim/e4-status.md`
- DES: `com.ispf.plugin.sim.engine.Replication`
- Пример: `examples/sim-sd/`

## Использование библиотеки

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
