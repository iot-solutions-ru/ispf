# ADR-0083: Формат sim-model-v1

## Статус

**Accepted** (дополнено 2026-12-16) — секции `bindings` / `population` / `writeBack`.

## Решение

1. `"format": "sim-model-v1"`, SemVer модели в `"version"`.
2. JSON Schema в `packages/ispf-plugin-sim/.../sim-model-v1.schema.json`. Неизвестные корневые поля — ошибки; разрешены `bindings`, `population`, `writeBack`.
3. Ошибки `{code, path, hint, docRef}`.
4. Секции MVP: time, parameters, inputs, distributions, resources, agents, networks, calendars, flow, init, outputs.
5. **`bindings`:** params/init из PlatformRef, агрегата Object Query или агрегата истории.
6. **`population`:** юниты агентов/ресурсов из Object Query `from`; стабильный id = путь объекта; опциональный `templateId` в Object Query. DEVICE пропускаются.
7. **`writeBack`:** по умолчанию `enabled=false`, лимит записей, цели CUSTOM / `sim-forecast-v1`, никогда DEVICE. Независимо от write-back каждый `sim_run` всегда зеркалит статус/KPI на переменные хаба **SIM_MODEL** (`simLastRunStatus`, `simKpiJson`, `simForecastValue`, …).
8. CEL — compile once.
9. Переменная объекта `modelJson`; секция бандла `simModels[]`.

## Связанное

- [0082-custom-des-sim-engine](0082-custom-des-sim-engine.md)
