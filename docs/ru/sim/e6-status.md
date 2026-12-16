# ISPF Sim Э6 — system dynamics (честно)

Э6 добавляет **опциональный** фундамент system dynamics в `ispf-plugin-sim` (`com.ispf.plugin.sim.sd.*`): stocks/flows, интегратор Эйлера с фиксированным шагом и **описанный** hybrid-hook для DES/ABM. **Без** производственной калибровки и **без** встраивания в `Replication` или JSON sim-model в этом срезе.

## Реализовано

| Область | Содержимое |
|---------|------------|
| **Stocks & flows** | `Stock`, `Flow`, `SdModel` — net rate, сумма уровней, упорядоченный `stocksSnapshot()` уровней. Нечисловые уровни/скорости отклоняются; **без** clamp ≥0 (только документировано). |
| **Интегратор** | `EulerIntegrator` — явный Эйлер со счётчиком шагов и укороченным последним шагом; один проход по потокам за шаг. |
| **Hybrid hook** | `HybridSdBridge` + `RecordingStub` — требует `simTime == model.timeMinutes()` (сначала `integrateTo`); все ключи дельт проверяются до применения. |
| **Тесты** | Сохранение массы, рост/спад vs аналитика, hybrid stub, валидация (дубль id, неизвестный запас, `endTime < t`, нечисловая скорость, укороченный шаг). |

## Не заявлено / не сделано

| Тема | Честность |
|------|-----------|
| **Обязательность в продукте** | Э6 **опционален** в дорожной карте; SD можно не использовать. |
| **Калибровка** | Нет эталонных моделей и подгонки параметров — **только библиотечная математика**. |
| **Replication** | `Replication` **не** вызывает `SdModel` / `HybridSdBridge`; гибрид DES+SD — только дизайн. |
| **ABM** | Statechart/агенты не вызывают bridge; связывание — на стороне интегратора. |
| **Солверы** | Только явный Эйлер; нет RK4, stiff-схем, адаптивного шага. |
| **Неотрицательность** | Уровень может уйти в минус при большом шаге или перекачке; clamp — на стороне вызывающего. |
| **sim-model schema** | Нет блока `systemDynamics` в `sim-model-v1`; модели — Java API. |
| **REST / AI** | Нет новых API и agent tools для SD. |

## См. также

- `docs/en/sim/e6-status.md`
- Э5: `docs/ru/sim/e5-status.md`
- DES: `com.ispf.plugin.sim.engine.Replication`

## Пример (библиотека)

```java
SdModel model = new SdModel(
    List.of(new Stock("P", 100.0)),
    List.of(new Flow("growth", null, "P", m -> 0.1 * m.level("P"))));
new EulerIntegrator(0.05).integrateTo(model, 20.0);
```
