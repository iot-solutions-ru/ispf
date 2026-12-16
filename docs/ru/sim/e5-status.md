# ISPF Sim Э5 — digital twin connector (честно)

Э5 добавляет hooks цифрового двойника в `ispf-plugin-sim` (`com.ispf.plugin.sim.twin.*`) и тонкие серверные фасады (`SimTwinService`, `/api/v1/sim/twin/*`, agent tools). **Отраслевой / ERP Java** в ядро `ispf-server` **не** добавляется.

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
| **Agent tools** | `sim_map_live_state`, `sim_run_rolling_horizon`, `sim_compare_plan_fact`, **`sim_bind_preview`** (трек UI/agent). |

## Не заявлено / не сделано

| Тема | Честность |
|------|-----------|
| **Адаптеры ERP** | JSON или интеграторский `LiveStateAdapter`; драйверов SAP/1C/MTL в ядре нет. |
| **Будущие метки в history** | Не заявлено — write-back пишет текущие значения. |
| **Перенос сущностей/очередей** | Только уровни store и capacity ресурсов. |

## См. также

- `docs/en/sim/e5-status.md`
- Э4: `docs/ru/sim/e4-status.md`
