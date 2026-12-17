> **Язык:** Русское издание. Канонический английский: [en/sim/api-reference.md](../../en/sim/api-reference.md).

# ISPF Sim — справочник REST, функций и событий

Требуется аутентификация, если не указано иное. Пути `/api/v1/sim/**` канонизируются по tenant; ACL на `modelPath` (read/write — как в таблице).

## Модели

| Метод | Путь | ACL | Заметки |
|-------|------|-----|---------|
| GET | `/api/v1/sim/models/{path}` | read | Документ `modelJson` |
| PUT | `/api/v1/sim/models/{path}` | write | Валидация (раскрытие макросов) и сохранение |
| POST | `/api/v1/sim/models` | write на корень sim-models | Создание `SIM_MODEL` |
| POST | `/api/v1/sim/models/validate` | authenticated | Валидация без сохранения |

## Прогоны и эксперименты

| Метод | Путь | ACL | Заметки |
|-------|------|-----|---------|
| POST | `/api/v1/sim/experiments` | **write** | Очередь `sim_run`. Необязательные `horizonMinutes` (0 < n ≤ 366 суток) и `timeOriginMinutes` (>=0). `async=false` → 400 |
| POST | `/api/v1/sim/import/tabular` | authenticated | CSV (`text`) или XLSX (`base64`). Необязательные `filename`, `sheet`, `rename` вызывающего. Отраслевой схемы нет |
| GET | `/api/v1/sim/runs/{runId}` | read на модель | Статус, KPI, метаданные снимка |
| POST | `/api/v1/sim/runs/{runId}/cancel` | write | Cooperative cancel |
| POST | `/api/v1/sim/experiments/design` | write | Monte Carlo / sensitivity / CRN / optimizer (`sim_experiment`) |
| GET | `/api/v1/sim/experiments/{experimentId}` | read | Статус / результаты дизайна |
| POST | `/api/v1/sim/experiments/sd-calibration` | authenticated | Демо Э6 trajectory LSQ (жёсткие sync-лимиты) |

Типы job: `sim_run`, `sim_experiment` через **`PlatformJobExecutor`** (не hardcode в планировщике).

## Twin

| Метод | Путь | ACL | Заметки |
|-------|------|-----|---------|
| POST | `/api/v1/sim/twin/bind-preview` | read | Резолв `bindings` / `population` из **дерева** |
| POST | `/api/v1/sim/twin/map` | read (write при импорте) | Нужен `modelPath`. Опциональный object-tree `snapshot` + `import:true` = тонкий импорт (tenant/ACL на каждый путь, без DEVICE), затем резолв. `mapping` / table snapshot отвергаются |
| POST | `/api/v1/sim/twin/rolling-horizon` | write | Нужен `modelPath`; входы из bindings дерева. Канал `mapping`/`snapshot` отвергается |
| POST | `/api/v1/sim/twin/plan-fact` | read | Заглушка сравнения KPI план/факт |

## Функция хаба (BFF)

`POST /api/v1/bff/invoke` на SINGLETON/INSTANCE с функцией `sim_run` или `simRun`:

```json
{ "modelPath": "root.platform.sim-models.demo", "params": { "craneCount": 4 }, "seed": 1 }
```

Нужна **запись** на канонический путь модели. Ставит platform job (`async=false` отвергается).

## Automation-события (на пути SIM_MODEL)

| Событие | Когда | Поля payload (схема `simRunEvent`) |
|---------|-------|-------------------------------------|
| `runCompleted` | Успешный `sim_run` | `runId`, `status`, `resultsHash`, `kpiJson` |
| `runFailed` | Ошибка `sim_run` | `runId`, `status`, `error` |
| `forecastDeviation` | При вызове с plan/fact | `runId`, `status`, деталь |

Best-effort, если журнал событий выключен. Подписка — обычные automation / workflow triggers.

## Agent-инструменты

| Инструмент | Роль |
|------------|------|
| `sim_bind_preview` | Предпросмотр bindings/population (`modelPath` обязателен) |
| `sim_map_live_state` | Как `/twin/map` |
| `sim_run_rolling_horizon` | Как `/twin/rolling-horizon` |
| `sim_compare_plan_fact` | Заглушка план/факт |

## Переменные хаба (структура SIM_MODEL)

| Переменная | Смысл |
|------------|--------|
| `modelJson` | Документ модели |
| `runProgressPct` / `runProgressMessage` | Прогресс job |
| `simLastRunStatus` | `COMPLETED` / `FAILED` / … |
| `simKpiJson` | Последняя карта KPI (JSON-строка) |
| `simForecastValue` | Основной скаляр прогноза |
| `simLastRunId` / `simLastResultsHash` | Идентичность последнего прогона |

## Связанное

- [Интеграция с платформой](platform-integration.md) · [Руководство аналитика](analyst-guide.md) · [e5-status.md](e5-status.md)
