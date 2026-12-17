> **Язык:** Русское издание. Канонический английский: [en/sim/analyst-guide.md](../../en/sim/analyst-guide.md).

# ISPF Sim — руководство аналитика

Как запускать и смотреть симуляции из Web Console без Java.

## Предпосылки

- ISPF запущен (из исходников: API `:8080` + консоль `:5173`; portable/контейнер: консоль на `:8080`). Для старта прогона нужна **запись** на путь модели.
- Объект `SIM_MODEL` под `root.platform.sim-models.*` (или установите пример, например `examples/nmtp-sim`).

## Открыть модель

1. В Explorer откройте `root.platform.sim-models.<name>`.
2. Откроется специализированный **редактор sim-model** (JSON / Flow / Twin / Run / Experiments).
3. На CUSTOM / INSTANCE-хосте двойника вкладка инспектора **Симуляция** показывает контекст; для `SIM_MODEL` можно открыть редактор модели.

## Вкладка Twin (bindings и population)

На **Twin**:

- **Bindings** связывают живые переменные дерева (или агрегаты query/history) с `parameters` / `init` модели. Сначала путь объекта, затем имя переменной. Структурные источники (`historyAggregate`, `queryAggregate`) сохраняются — при подсказке о structured source правьте их в JSON.
- **Population** наполняет ресурсы / агентов из Object Query (`sourcePathPattern`, `objectTypes`, опционально `templateId`). Предпочтительны `CUSTOM` / `INSTANCE` / `SINGLETON` / `FOLDER`. **DEVICE — не хост двойника** и не предлагается в списке типов.

Предпросмотр по живому дереву: REST `POST /api/v1/sim/twin/bind-preview` с `modelPath` (или агент-инструмент `sim_bind_preview`).

## Запуск прогона

1. Вкладка **Run** → поставить job в очередь (или Experiments для Monte Carlo / sensitivity / CRN / optimizer).
2. Старт требует ACL **write** на модель. Прогресс — в переменных хаба (`runProgressPct`, `runProgressMessage`) и по `/ws/objects`.
3. После завершения смотрите зеркала хаба: `simLastRunStatus`, `simKpiJson`, `simForecastValue`, `simLastRunId`, `simLastResultsHash`. Полная строка — `GET /api/v1/sim/runs/{runId}`.

Отмена — через API управления run/job (cooperative cancel + статус `CANCELLED`).

## Чего не ждать

- Подстановки table JSON snapshot вместо живого дерева (отклоняется). Object-tree snapshot только импортирует значения в переменные, затем источник — дерево.
- Write-back на DEVICE (всегда отказ).
- Документации single-PC / bundled-JRE в этом треке (отдельно у владельца).

## Дальше

- Собрать решение: [Руководство автора бандла](bundle-author-guide.md)
- Правила интеграции: [Интеграция с платформой](platform-integration.md)
- REST: [Справочник API](api-reference.md)
- Честность этапа: [e5-status.md](e5-status.md)
