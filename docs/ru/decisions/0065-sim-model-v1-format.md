# ADR-0065: Формат sim-model-v1

## Статус

**Proposed** (2026-12-16)

## Решение

1. `"format": "sim-model-v1"`, SemVer модели в `"version"`.
2. JSON Schema в `packages/ispf-plugin-sim/.../sim-model-v1.schema.json`.
3. Ошибки `{code, path, hint, docRef}`.
4. Секции MVP: time, parameters, inputs, distributions, resources, agents, networks, calendars, flow, init, outputs.
5. CEL — compile once.
6. Переменная объекта `modelJson`; секция бандла `simModels[]`.

## Связанное

- [0064-custom-des-sim-engine](0064-custom-des-sim-engine.md)
