> **Язык:** Русское издание. Канонический английский: [en/sim/platform-integration.md](../../en/sim/platform-integration.md).

# ISPF Sim — интеграция с платформой

> **Статус:** Стабильно для Э5 tree twin path. Честные ограничения этапа: [e5-status.md](e5-status.md).

Как ISPF Sim встраивается в нативные механизмы платформы. **Без обходов:** live-state, ACL, jobs, события, UI, AI-инструменты и бандлы используют те же швы, что и остальные возможности платформы.

## Модель

```text
SIM_MODEL (root.platform.sim-models.*)
  modelJson          ← документ sim-model-v1 (bindings / population / writeBack / flow)
  runProgress*       ← прогресс во время job
  simLastRunStatus   ← всегда зеркалится после прогона
  simKpiJson / simForecastValue / simLastRunId / simLastResultsHash

CUSTOM-двойник (из INSTANCE)  ← опциональные цели writeBack + MIXIN sim-forecast-v1
DEVICE                        ← только драйверы / сырая телеметрия (не хост двойника)

platform_jobs (sim_run) ──► PlatformJobExecutor ──► callForOwnerPath(modelPath)
                         └── SimObjectAccess (дерево / история / события)
```

Двойник = **CUSTOM** из **INSTANCE**; хаб решения = **SINGLETON**. См. [принципы приложений](../application-principles.md) и ADR [0060](../decisions/0060-solution-authoring-constraints.md).

## Швы

| Задача | Шов платформы | Код Sim |
|--------|---------------|---------|
| Дерево / ACL / tenant | `SimObjectAccess` (`ispf-server-spi`) | bindings, write-back, зеркало результатов, события |
| Агрегаты истории | `VariableHistoryService` через SPI | источники `historyAggregate` |
| Object Query / population | `ObjectQueryService` + опциональный `templateId` | `population[].from` |
| Jobs | `PlatformJobExecutor` | `SimRunJobExecutor`, `SimExperimentDesignJobExecutor` |
| Tenant в фоне | `ObjectTreeTenantContext.callForOwnerPath` | каждый `sim_run` / design-эксперимент |
| Member ACL (интерактив) | `SimMemberAclFilter` + `callAsMember` | весь HTTP `/api/v1/sim/**`; agent twin tools |
| System ACL (задачи) | `VariableAclRequestContext.callAsSystem` | `SimRunJobExecutor`, design-эксперименты |
| События | `EventService.fireAutomation` | `runCompleted` / `runFailed` / `forecastDeviation` |
| UI | вкладка **Симуляция** + специализированный редактор `SIM_MODEL` | локали en/ru/de/zh |
| AI | инструменты в стиле ObjectTreePort + `sim_bind_preview` | agent pack |
| Бандлы | `simModels[]` в стандартном `bundle.json` | applier бандла |

`SimObjectAccessService` может вызывать `ObjectManager` **внутри реализации SPI** (как `WorkflowObjectAccessService`). Sim-сервисы и обработчик функции `sim_run` **не** импортируют `ObjectManager`.

**MEMBER vs SYSTEM (ACL):** интерактивные запросы `/api/v1/sim/**` входят в **MEMBER** через `SimMemberAclFilter` (twin/agent tools также вызывают `callAsMember`), поэтому `requireAuthorized*` / чтение истории проверяют ACL переменных вызывающего. Фоновые задания входят в **SYSTEM** явно через `callAsSystem` внутри `callForOwnerPath(modelPath)` (прецедент WorkflowObjectAccess): member ACL из `SecurityContextHolder` **не** перепроверяется. Один только заполненный `SecurityContextHolder` **не** включает member ACL — забытый `callAsMember` / фильтр оставил бы SYSTEM открытым; поэтому фильтр оборачивает каждый sim HTTP-путь. Зеркала хаба на пути задания — system-write; opt-in write-back на CUSTOM — через `SimObjectAccess` под tenant владельца.

**ACL при захвате входов (намеренно):** `SimInputs.capture` при постановке в очередь идёт под **MEMBER ACL вызывающего** (тот же `SimMemberAclFilter` / `callAsMember`, что и REST). Привязки, агрегаты истории и популяция, которые вызывающий читать не может, остаются пустыми/с предупреждениями в зафиксированном снимке — при выполнении job они **не** перечитываются с SYSTEM-повышением. Старые задания без снимка по-прежнему один раз резолвят дерево на старте job под SYSTEM + `callForOwnerPath` (только legacy-fallback).

## Live-state (только дерево)

1. При постановке задания сервер фиксирует документ модели, параметры, начальное состояние и состав объектов из дерева (`SimTwinBindingService`) **от имени пользователя, поставившего задание**. Параметры сценария имеют приоритет над привязками.
2. Одиночный запуск читает `sim_runs.input_snapshot_json`, серии и оптимизатор используют `inputSnapshot` в `plan_json`. Изменение дерева после постановки не меняет эти входы. Для старых заданий без снимка входы берутся из дерева на старте (SYSTEM-fallback).
3. `POST /api/v1/sim/twin/map` требует `modelPath`. Опциональный object-tree `snapshot` — **тонкий импорт** только при `import:true`: каждый путь проверяется на tenant/ACL записи, цели **DEVICE** отвергаются, значения приводятся к схеме переменной, затем резолв bindings. Table-формат и любой `mapping` отвергаются. Без `import:true` для read-only используйте `/twin/bind-preview`.
4. `POST /api/v1/sim/twin/rolling-horizon` требует `modelPath` и берёт входы из дерева на каждое окно (при `CARRY_WINS` тёплый старт всё ещё выигрывает коллизии store/resource); `mapping`/`snapshot` как канал движка отвергается.
5. Лаборатория/тесты могут использовать `LiveStateMapper` / `SyntheticLiveStateAdapter` — это не прод-параллельный канал.

## Видимость результатов

| Поверхность | Когда |
|-------------|-------|
| Переменные хаба `simLastRunStatus`, `simKpiJson`, `simForecastValue`, … | **Всегда** после `sim_run` (`SimRunResultMirror`) |
| `runProgressPct` / `runProgressMessage` | Во время job |
| Automation-события на пути модели | `runCompleted` / `runFailed` (best-effort) |
| Opt-in write-back на CUSTOM | Только при `writeBack.enabled=true` (никогда DEVICE); mixin всегда обновляет `simForecastValue` (`0` при отсутствии/неконечном KPI, как на хабе) |
| Таблицы `sim_runs` / `sim_experiments` | Хранилище записи + опрос REST |

## Чеклист аудита обходов

Ожидания grep для приёмки (пусто или с обоснованием):

- Нет импортов `ObjectManager` в `com.ispf.server.sim` и `SimRunFunctionHandler` (только SPI).
- Нет жёсткого `switch` по `sim_run` / `sim_experiment` в `PlatformJobWorkerScheduler`.
- Нет HTTP-клиента из runtime sim обратно в REST ISPF за деревом/состоянием.
- Нет пути движка, который ест JSON snapshot вызывающего без импорта в дерево.

Обоснованные исключения: реализация `SimObjectAccessService` и bootstrap каталога (например `SimForecastMixinBootstrap`) — тот же класс кода, что и другие platform bootstraps.

## Связанное

- [Руководство аналитика](analyst-guide.md) · [Автор бандла](bundle-author-guide.md) · [Справочник API](api-reference.md)
- ADR [0082](../decisions/0082-custom-des-sim-engine.md) · [0083](../decisions/0083-sim-model-v1-format.md)

## Управление и публикация

Скользящий прогноз заново читает привязки перед каждым окном. Состав объектов фиксируется на весь запрос. Окна рассчитываются последовательно в HTTP-запросе, без ожидания реального времени.

Пауза, скорость и инспектор доступны на узле исполнения. На другом узле `running=true` и `localControl=false` означают, что интерактив нужно направлять на holder; API не отдаёт внутренний `holder_id`. Отмена проходит через БД.

Задайте `outputs.forecastKpi` и `outputs.forecastUnit`. Без ключа проверяются по порядку throughput, W, avgWait, departures. Читайте `simForecastMetaJson` вместе с `simForecastValue` после COMPLETED. Проверяйте совпадение `runId` и `valid=true`. При отсутствии KPI значение 0 с `valid=false` не является прогнозом. Статус хаба может кратко показать `PUBLISHING` во время записи зеркала; сбой посередине всё равно выставляет терминальный статус (`COMPLETED` / `FAILED` / `CANCELLED`).
