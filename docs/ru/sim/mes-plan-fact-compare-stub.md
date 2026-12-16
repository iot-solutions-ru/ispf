> **Язык:** Русское издание. Канонический английский: [en/sim/mes-plan-fact-compare-stub.md](../../en/sim/mes-plan-fact-compare-stub.md).

# Сравнение план/факт MES — заглушка библиотеки (Э5)

Э5 фиксирует **stub-интерфейс** для сопоставления **прогнозных KPI** симуляции с **фактическими** строками (таблицы MES, historian, выгрузки ERP). Готовые адаптеры ERP в `ispf-plugin-sim` **не поставляются**.

## Контракт

Интерфейс: `com.ispf.plugin.sim.twin.mes.PlanFactKpiComparator`

| Тип | Назначение |
|-----|------------|
| `PlanFactKpiRow` | id KPI, ЕИ, числовое значение |
| `PlanFactCompareSpec` | Относительный и абсолютный допуск (`defaults()` = 5% относительный, абсолютный **0** — безопасно для долей OEE) |
| `PlanFactCompareResult` | `OK` или `MISMATCH` и дельты по KPI |

Референс: `PlanFactKpiComparator.DefaultStub` — join по `kpiId`, только допуски. Отсутствие факта = mismatch (`actual`/`delta` = `NaN`).

### Ограничения DefaultStub (фундамент)

| Поведение | Честность |
|-----------|-----------|
| **`uom` не сравнивается** | `т` и `кг` сходятся только по `kpiId` |
| **Дубли KPI в факте** | Побеждает последняя строка |
| **KPI только в факте** | Есть в факте, нет в прогнозе → **не попадают** в отчёт |
| **`status` строкой** | `"OK"` / `"MISMATCH"` (enum пока нет) |

## Планируемая интеграция (вне ядра)

1. **Прогноз** — KPI из `SimResults` или experiment после окна rolling horizon.
2. **Факт** — SQL/BFF в таблицы вроде `mes_exec_fact` (в application bundle).
3. **Сравнение** — `compare(...)`; отображение в hosted MES UI.

Подробнее на английском: `docs/en/sim/mes-plan-fact-compare-stub.md`.

## Честность

| Тема | Статус |
|------|--------|
| Коннекторы SAP / 1С / проприетарный ERP | **Не заявлены** |
| Автопубликация отклонений в workflow MES | **Не подключено** |
| AI agent tools для план/факт | **Не заявлены** — `docs/ru/sim/e5-status.md` |
