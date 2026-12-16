# ISPF Sim Э2 — статус фундамента (честно)

Э2 опирается на **собственное DES-ядро** (Э1). Без JaamSim. Без отраслевого Java в `ispf-server`.

## Реализовано в этом фундаменте

| Область | Что вошло |
|---------|-----------|
| **Схема** | В `sim-model-v1` опциональны `diagramJson`, `statecharts`, `scenarios[]` (JSON Schema + allow-list валидатора). |
| **ABM v1 (Java)** | `Statechart`, `AgentMailbox`, `SimMessage`, `StatechartRuntime` и unit-тесты (переход по сообщению, no-op при guard). |
| **Управление прогоном** | `RunControl` + `InteractiveClock`; `Replication` уважает паузу **между** событиями; тесты на неизменность `resultsHash` при speed=1 и pause/resume на границах. |
| **@ispf/sim-viz** | Round-trip flow, `SimCanvas2D`, заглушка `SimViewer3D`, vitest. |
| **Web console** | Вкладки JSON / Flow / Run в `SimModelEditorPanel` (Run — локальные заглушки). |

## Не заявлено / не сделано

| Критерий | Честность |
|----------|-----------|
| **Аналитик ≤1 ч** | Экспертное сопровождение **не** закрывается автоматически. |
| **Анимация вагонов НМТП** | Не заявлена, пока нет связки данных + viz. |
| **2D 2000 @ 30fps** | API `measureFps` есть; jsdom/CI **не** доказывает 30fps на реальном canvas. |
| **3D 500 @ 30fps** | `SimViewer3D` — **заглушка** без WebGL. |
| **Живой DES из UI** | Run-вкладка — только локальный state; REST/WS stepping не подключён. |
| **Statecharts в цикле DES** | ABM пока библиотека + тесты, не привязана к сущностям `Replication`. |
| **CEL-guard в statecharts** | В тестах — предикаты по строке; движок выражений позже. |

## См. также

- Э1: `docs/en/sim/e1-acceptance-status.md`
- ADR: `docs/en/decisions/0082-custom-des-sim-engine.md`, `0083-sim-model-v1-format.md`