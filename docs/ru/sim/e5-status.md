> **Язык:** Русское издание. Канонический английский: [en/sim/e5-status.md](../../en/sim/e5-status.md).

# ISPF Sim Э5 — digital twin connector (честно)

Э5 добавляет hooks цифрового двойника в `ispf-plugin-sim` (`com.ispf.plugin.sim.twin.*`) и тонкие серверные фасады (`SimTwinService`, `/api/v1/sim/twin/*`, agent tools). **Отраслевой / ERP Java** в ядро `ispf-server` **не** добавляется.

Руководства (не только статус): [platform-integration.md](platform-integration.md) · [analyst-guide.md](analyst-guide.md) · [bundle-author-guide.md](bundle-author-guide.md) · [api-reference.md](api-reference.md) · [README.md](README.md).

## Реализовано

| Область | Содержимое |
|---------|------------|
| **Live-state** | **Источник — дерево.** Прод resolve через `SimTwinBindingService` + `SimObjectAccess`. `/twin/map` требует `modelPath`; object-tree `snapshot` — только тонкий импорт в переменные дерева (table snapshot отвергается). |
| **LiveStateAdapter SPI** | `SyntheticLiveStateAdapter` (лаборатория). Платформа: **`TreeLiveStateAdapter`** / bindings через **`SimObjectAccess`** (ACL + tenant). **Нет** драйверов ERP в `ispf-server`. |
| **bindings / population** | Корневые секции sim-model-v1: PlatformRef / OQ / history; population из Object Query (`templateId` опционален); audit-снимок в `sim_runs.input_snapshot_json`. |
| **Результаты на объектах** | Каждый `sim_run` зеркалит статус/KPI на переменные SIM_MODEL (`SimRunResultMirror`). Opt-in `writeBack` — на CUSTOM / `sim-forecast-v1`, **никогда DEVICE**. |
| **События / jobs** | `runCompleted` / `runFailed` / `forecastDeviation`. `PlatformJobExecutor`; sim jobs через `callForOwnerPath`. |
| **Completeness** | `LiveStateMapper#completeness` — `coveragePct`, `bound`, `missing`, `totalBindings`. |
| **Rolling horizon** | План окон + `WarmStartState`; лимиты 48 / 1440 / 10080. |
| **preferLive / коллизии** | `CARRY_WINS` (по умолчанию) или `LIVE_WINS`. |
| **План/факт** | `PlanFactKpiComparator`, `DefaultStub`. |
| **REST** | `POST /api/v1/sim/twin/map`, `/twin/rolling-horizon`, `/twin/plan-fact`, `/twin/bind-preview` + ACL. |
| **Agent tools** | `sim_map_live_state`, `sim_run_rolling_horizon`, `sim_compare_plan_fact`, **`sim_bind_preview`**. |
| **Консоль** | Вкладка **Симуляция** (CUSTOM / INSTANCE / SIM_MODEL); Twin-вкладка редактора модели (en/ru/de/zh). |

## Rolling horizon — честность

| Утверждение | Факт |
|-------------|------|
| `durationMinutes` окна задаёт горизонт DES | **Да** |
| Состояние store/resource в конце окна питает следующее | **Да** при `warmStart=true` |
| Коллизия carry vs live | **CARRY_WINS** по умолчанию; **LIVE_WINS** при `preferLive` |
| `startOffsetMinutes` двигает календарь модели | **Нет** — каждое окно с модельного времени 0 |
| Синхронизация со сменой MES | **Нет** |

## Не заявлено / не сделано

| Тема | Честность |
|------|-----------|
| **Адаптеры ERP** | JSON или интеграторский `LiveStateAdapter`; драйверов SAP/1C/MTL в ядре нет. |
| **Отдельный cron pull дерева** | Разрешение привязок при постановке `sim_run`; отдельного cron нет. |
| **Будущие метки в history** | Не заявлено — write-back пишет текущие значения. |
| **Перенос сущностей/очередей** | Только уровни store и capacity ресурсов. |

## См. также

- [Интеграция с платформой](platform-integration.md) (чек-лист аудита обходов)
- [Справочник API](api-reference.md)
- Э4: [e4-status.md](e4-status.md)
- План/факт: [mes-plan-fact-compare-stub.md](mes-plan-fact-compare-stub.md)
- ADR [0082](../decisions/0082-custom-des-sim-engine.md) · [0083](../decisions/0083-sim-model-v1-format.md)
