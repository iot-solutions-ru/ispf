# ISPF Sim Э5 — digital twin connector (честно)

Э5 добавляет **библиотечные** hooks в `ispf-plugin-sim` (`com.ispf.plugin.sim.twin.*`): live-state mapping, **расписание** rolling horizon и интерфейс план/факт MES. **Отраслевой Java** в ядро `ispf-server` **не** добавляется.

## Реализовано

| Область | Содержимое |
|---------|------------|
| **Live-state** | `LiveStateSnapshot`, `LiveStateMapper`, `LiveStateConnector` — JSON снимок object-tree или таблицы → `params` и `initState`. Неизвестный `format` и пустые поля mapping отклоняются. `initMapRows` всегда пишет `storeId + ".tons"`. |
| **Rolling horizon (расписание + независимые прогоны)** | `RollingHorizonPlan`, `RollingHorizonRunner` — окна, re-seed прогноза, hook live-state по индексу окна. |
| **План/факт** | `PlanFactKpiComparator`, `DefaultStub`; абсолютный допуск по умолчанию **0** (относительный 5%); `docs/ru/sim/mes-plan-fact-compare-stub.md`. |
| **Тесты** | `LiveStateMapperTest`, `RollingHorizonPlanTest`, `PlanFactKpiComparatorTest`. |

## Rolling horizon — честно

`RollingHorizonRunner` делает **N независимых прогонов с разными сидами**, а не настоящий скользящий горизонт с переносом состояния:

| Ожидание | Факт в Э5 |
|----------|-----------|
| Длительность окна задаёт горизонт DES | **Нет** — каждый прогон на `horizonTicks` модели |
| Смещение окна двигает модельное время | **Нет** — каждый прогон с нуля |
| Состояние конца окна i → окно i+1 | **Нет** |
| `durationMinutes` / `startOffsetMinutes` | Метаданные расписания и mix для сида |

Настоящий rolling horizon (override длительности + warm-start) потребует доработок `Replication` вне этого среза.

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
| **Настоящий rolling horizon** | См. таблицу выше — только независимые seeded runs. |

## См. также

- `docs/en/sim/e5-status.md`
- Э4: `docs/ru/sim/e4-status.md`
