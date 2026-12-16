# ISPF Sim Э5 — digital twin connector (честно)

Э5 добавляет **библиотечные** hooks в `ispf-plugin-sim` (`com.ispf.plugin.sim.twin.*`): live-state mapping, rolling horizon, интерфейс план/факт MES. **Отраслевой Java** в ядро `ispf-server` **не** добавляется.

## Реализовано

| Область | Содержимое |
|---------|------------|
| **Live-state** | `LiveStateSnapshot`, `LiveStateMapper`, `LiveStateConnector` — JSON снимок object-tree или таблицы → `params` и `initState`. |
| **Rolling horizon** | `RollingHorizonPlan`, `RollingHorizonRunner` — окна, re-seed прогноза, hook live-state по индексу окна. |
| **План/факт** | `PlanFactKpiComparator`, `DefaultStub`; `docs/ru/sim/mes-plan-fact-compare-stub.md`. |
| **Тесты** | `LiveStateMapperTest`, `RollingHorizonPlanTest`, `PlanFactKpiComparatorTest`. |

## Не заявлено / не сделано

| Тема | Честность |
|------|-----------|
| **Адаптеры ERP заказчика** | **Не заявлены** — JSON поставляет интегратор. |
| **AI agent tools** | **Не заявлены** — нет новых MCP/tools для twin/plan-fact. |
| **Полнота** | Отчёт **только на уровне библиотеки**; прод-контур — bundle + historian + эксплуатация. |
| **Опрос object-tree** | Нет фонового job ISPF; только push snapshot в библиотеку. |
| **Синхронизация с календарём MES** | Смещения окон — минуты модели, не смены. |
| **REST** | Нет `/api/v1/sim/twin/*` в этом срезе. |
| **Сертифицированная точность** | Правила mapping задаёт интегратор. |

## См. также

- `docs/en/sim/e5-status.md`
- Э4: `docs/ru/sim/e4-status.md`