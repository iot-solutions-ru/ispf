> **Язык:** Русское издание. Канонический английский: [en/sim/README.md](../../en/sim/README.md).

# ISPF Sim — указатель документации

ISPF Sim — встроенное дискретно-событийное моделирование платформы (`sim-model-v1`). Это **часть ISPF**, а не отдельное desktop-приложение: прогоны идут через platform jobs, дерево объектов, ACL/tenant, события, бандлы и Web Console.

## С чего начать

| Аудитория | Руководство |
|-----------|-------------|
| Аналитики / планировщики | [Руководство аналитика](analyst-guide.md) |
| Авторы решений / бандлов | [Руководство автора бандла](bundle-author-guide.md) |
| Интеграторы / инженеры платформы | [Интеграция с платформой](platform-integration.md) |
| REST / BFF / события | [Справочник API](api-reference.md) |
| Авторы моделей | [Расширения ядра](kernel-extensions.md) |
| Интерфейс оператора | [Набор компонентов](ui-kit.md) |

## Архитектурные решения

| ADR | Тема |
|-----|------|
| [0082](../decisions/0082-custom-des-sim-engine.md) | Собственное ядро DES, `SimObjectAccess`, `PlatformJobExecutor`, запрет обходов платформы |
| [0083](../decisions/0083-sim-model-v1-format.md) | Схема `sim-model-v1`: `bindings`, `population`, `writeBack` |

## Статус этапов (честно)

| Этап | Документ |
|------|----------|
| Э1 приёмка | [e1-acceptance-status.md](e1-acceptance-status.md) |
| Э2 viz / ABM | [e2-status.md](e2-status.md) |
| Э3 эксперименты | [e3-status.md](e3-status.md) |
| Э4 библиотеки | [e4-status.md](e4-status.md) |
| Э5 цифровой двойник / интеграция | [e5-status.md](e5-status.md) |
| Э6 системная динамика | [e6-status.md](e6-status.md) |
| План валидации | [validation-plan.md](validation-plan.md) |
| Кросс-проверка SimPy/Salabim (только тесты) | [crosscheck-simpy-salabim.md](crosscheck-simpy-salabim.md) |
| Заглушка план/факт MES | [mes-plan-fact-compare-stub.md](mes-plan-fact-compare-stub.md) |

## Жёсткие правила (приёмка)

1. **Источник live-state — дерево** — PlatformRef, Object Query и история через `SimObjectAccess`. Параллельного JSON-канала в движок нет.
2. **Без прямого `ObjectManager`** в sim-интеграции — только `SimObjectAccess` (ACL + tenant).
3. **Результаты видны в платформе** — переменные хаба SIM_MODEL + automation-события; таблицы `sim_*` — хранилище записи.
4. **Jobs** — только `PlatformJobExecutor` (`sim_run`, `sim_experiment`).
5. **DEVICE** никогда не является хостом двойника и целью write-back ([0060](../decisions/0060-solution-authoring-constraints.md)).

Вход в обучение: [Как устроен ISPF](../learn.md).
