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
9. Live-state: `TreeLiveStateAdapter` через `SimObjectAccess`. Write-back по умолчанию выключен, с лимитом записи, только CUSTOM / MIXIN `sim-forecast-v1`, никогда DEVICE; без будущих меток времени в history без проверки store.
10. События: `runCompleted` / `runFailed` / `forecastDeviation` через `EventService.fireAutomation`.

## Связанное

- [0083-sim-model-v1-format](0083-sim-model-v1-format.md)
- [docs/ru/sim/validation-plan.md](../sim/validation-plan.md)
