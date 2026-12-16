# ADR-0082: Собственное ядро DES (ISPF Sim)

## Статус

**Proposed** (2026-12-16) — Э0 / Э1 MVP.

## Контекст

Нужно дискретно-событийное моделирование внутри ISPF. Сторонние DES (JaamSim, SimPy, Salabim) — только эталоны в тестах. Прецедент: ADR-0047 (свой BPMN), граница ADR-0001.

## Решение

1. Модули `ispf-plugin-sim` + `ispf-server-sim` (как workflow).
2. Модель — JSON `sim-model-v1` на `ObjectType.SIM_MODEL`; отраслевая логика — бандл, не Java в server.
3. CEL компилируется один раз в plugin.
4. Прогоны — `platform_jobs` (`sim_run`), прогресс через job + переменные хаба / `/ws/objects`, отмена cooperative + статус `CANCELLED`, heartbeat для TTL.
5. Права — ACL / `invokeRoles`, без ролей `sim-*`.
6. Хранение — `sim_*` в PostgreSQL/H2; ClickHouse не обязателен в Э1.
7. ГСЧ — LXM, мастер-сид, потоки на элемент. Сид потока: `SHA-256(UTF-8(имя) || 0x00 || LE64(мастер))`, первые 8 байт LE (вместо слабого `31*h+char`). Кросс-проверка с SimPy/Salabim/JaamSim — **независимые ГСЧ и разные сиды репликаций**, ворота Welch/CI/KS + аналитика; одинаковый поток между движками **не** заявка валидации.
8. REST-старт только async (`platform_jobs`); `async=false` отвергается. Пути `/api/v1/sim/**` и BFF `sim_run` требуют `ObjectAccessService` на путь модели. Приёмка Э1 — частичная (см. чеклист PR).

## Связанное

- [0083-sim-model-v1-format](0083-sim-model-v1-format.md)
- [docs/ru/sim/validation-plan.md](../sim/validation-plan.md)
