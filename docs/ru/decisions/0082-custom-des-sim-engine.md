# ADR-0082: Собственное ядро DES (ISPF Sim)

## Статус

**Accepted** (дополнено 2026-12-16) — Э0–Э6; интеграция с деревом через `SimObjectAccess` / `PlatformJobExecutor`.

## Контекст

Нужно дискретно-событийное моделирование внутри ISPF. Сторонние DES (JaamSim, SimPy, Salabim) — только эталоны в тестах. Прецедент: ADR-0047 (свой BPMN), граница ADR-0001.

Цифровой двойник — объект **CUSTOM**, созданный из шаблона **INSTANCE** (SINGLETON = хаб логики решения; MIXIN = переменные/правила). По [0060](0060-solution-authoring-constraints.md) **DEVICE** — только драйвер / сырая телеметрия; не цель write-back симуляции.

## Решение

1. Модули `ispf-plugin-sim` + сервисы в `ispf-server` (`com.ispf.server.sim`). Доступ к дереву / истории / событиям — SPI **`SimObjectAccess`** (как `WorkflowObjectAccess`); без прямого импорта `ObjectManager` из sim-интеграции. Типы job — бины **`PlatformJobExecutor`**; прогон как владелец модели через `callForOwnerPath`.
2. Модель — JSON `sim-model-v1` на `ObjectType.SIM_MODEL`; отраслевая логика — бандл, не Java в server.
3. CEL компилируется один раз в plugin.
4. Прогоны — `platform_jobs` (`sim_run`), прогресс через job + переменные хаба / `/ws/objects`, отмена cooperative + статус `CANCELLED`, heartbeat для TTL.
5. Права — ACL / `invokeRoles`, без ролей `sim-*`.
6. Хранение — `sim_*` в PostgreSQL/H2 (+ MySQL/MSSQL/Oracle миграции); ClickHouse не обязателен в Э1. Снимок входных данных — `sim_runs.input_snapshot_json`.
7. ГСЧ — LXM, мастер-сид, потоки на элемент. Сид потока: `SHA-256(UTF-8(имя) || 0x00 || LE64(мастер))`, первые 8 байт LE. Кросс-проверка — независимые ГСЧ.
8. REST-старт только async; `async=false` отвергается. Пути `/api/v1/sim/**` требуют ACL на путь модели.
9. Live-state (**без обхода**): единственный источник — дерево через `SimObjectAccess` / PlatformRef / Object Query / историю (`SimTwinBindingService`). `input_snapshot_json` — audit-копия, не второй канал в движок. `/twin/map` принимает object-tree snapshot только как тонкий импорт в переменные дерева; table snapshot и mapping/snapshot как канал движка отвергаются.
10. Результаты на платформе: каждый `sim_run` зеркалит статус/KPI на переменные хаба SIM_MODEL (`SimRunResultMirror`). Opt-in write-back — на CUSTOM / `sim-forecast-v1`, никогда DEVICE. Таблицы `sim_*` — хранилище записи.
11. События: `runCompleted` / `runFailed` / `forecastDeviation` через `EventService.fireAutomation`.
12. Запрет обходов платформы: без прямого `ObjectManager` в sim-интеграции, без hardcode типов job в планировщике, без HTTP-на-себя за деревом. UI — панели объектов; AI — `sim_bind_preview`; бандлы — `simModels[]`. Приёмка включает аудит обходов ([platform-integration.md](../sim/platform-integration.md)).

## Связанное

- [0083-sim-model-v1-format](0083-sim-model-v1-format.md)
- [docs/ru/sim/validation-plan.md](../sim/validation-plan.md)
- [docs/ru/sim/platform-integration.md](../sim/platform-integration.md)
- [docs/ru/sim/api-reference.md](../sim/api-reference.md)
