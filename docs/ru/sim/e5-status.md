# ISPF Sim Э5 — digital twin connector (честно)

Э5 добавляет hooks цифрового двойника в `ispf-plugin-sim` (`com.ispf.plugin.sim.twin.*`) и тонкие серверные фасады (`SimTwinService`, `/api/v1/sim/twin/*`, agent tools). **Отраслевой / ERP Java** в ядро `ispf-server` **не** добавляется.

## Реализовано

| Область | Содержимое |
|---------|------------|
| **Live-state** | `LiveStateSnapshot`, `LiveStateMapper`, `LiveStateConnector` — JSON снимок → `params` и `initState`. |
| **LiveStateAdapter SPI** | `LiveStateAdapter#pull()` → снимок. Лабораторная реализация: `SyntheticLiveStateAdapter` (детерминированный feed). Пока **не** через `ServiceLoader` / Spring bean — адаптер создаёт вызывающий код. **Нет** драйверов ERP в `ispf-server`. |
| **Completeness** | `LiveStateMapper#completeness` — `coveragePct`, `bound`, `missing`, `totalBindings`. |
| **Init target** | `initTarget` / `initTargetSuffix` (по умолчанию `.tons`); override `targetSuffix` на store. |
| **Rolling horizon** | План окон + `WarmStartState`: горизонт DES = `durationMinutes`; перенос `store.*.tons` и `resource.*.capacity`. Синхронные лимиты: макс. **48** окон, **1440** мин/окно, **10080** мин суммарно (сверх → 400). Cancel: `AtomicBoolean` через runner/`SimTwinService.runRollingHorizon(body, cancel)`. |
| **preferLive / коллизии** | `WarmStartCollisionMode`: **CARRY_WINS** (по умолчанию) или **LIVE_WINS**. REST/agent: `preferLive` или `warmStartCollision`. |
| **Horizon override** | Перегрузка `Replication#run(..., horizonMinutes)`. |
| **План/факт** | `PlanFactKpiComparator`, `DefaultStub`; абсолютный допуск по умолчанию **0** (относительный 5%). |
| **REST** | `POST /api/v1/sim/twin/map`, `/twin/rolling-horizon`, `/twin/plan-fact` + ACL. |
| **Agent tools** | `sim_map_live_state`, `sim_run_rolling_horizon`, `sim_compare_plan_fact`. |
| **Тесты** | `LiveStateMapperTest`, `SyntheticLiveStateAdapterTest`, `RollingHorizonPlanTest` (CARRY_WINS + LIVE_WINS), `PlanFactKpiComparatorTest`, ACL twin. |

## Rolling horizon — честно

| Ожидание | Факт |
|----------|------|
| Длительность окна задаёт горизонт DES | **Да** |
| Состояние конца окна i → окно i+1 | **Да** при `warmStart=true` |
| Коллизия carry vs live | По умолчанию **CARRY_WINS**; **LIVE_WINS** при `preferLive=true` / `warmStartCollision=LIVE_WINS` |
| Смещение окна двигает модельное время | **Нет** — каждый прогон с нуля |
| Синхронизация со сменами MES | **Нет** |

## Не заявлено / не сделано

| Тема | Честность |
|------|-----------|
| **Адаптеры ERP** | JSON или интеграторский `LiveStateAdapter`; драйверов SAP/1C/MTL в ядре нет. |
| **Фоновый опрос object-tree** | Нет cron job ISPF. |
| **Перенос сущностей/очередей** | Только уровни store и capacity ресурсов. |

## См. также

- `docs/en/sim/e5-status.md`
- Э4: `docs/ru/sim/e4-status.md`
