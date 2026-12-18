> **Язык:** русская версия. Английский оригинал: [en/decisions/0035-historian-dual-write.md](../../en/decisions/0035-historian-dual-write.md).

# ADR-0035: Historian dual-write (PostgreSQL + ClickHouse)

Статус: **Принято**  
Дата: 2026-07-06

## Контекст

Historian по умолчанию пишет в PostgreSQL/Timescale (`ispf.variable-history.store=jdbc`). ClickHouse уже поддерживается как **единственный** store (`store=clickhouse`) для high-throughput deployments ([0017-telemetry-ingest-pipeline](0017-telemetry-ingest-pipeline.md)).

Операторам нужен путь миграции: **OLTP-консистентные reads из PG**, аналитика/долгий retention в CH без cutover риска (BL-116).

## Решение

1. Флаг **`ispf.variable-history.dual-write-enabled=true`** при **`store=jdbc`** (default).
2. **`DualWriteVariableHistoryWriteStore`** (@Primary): JDBC primary + best-effort ClickHouse secondary.
3. Secondary failures **log + swallow** — не блокируют hot path телеметрии.
4. **Reads** остаются на JDBC (`JdbcVariableHistoryQueryStore`) до явного переключения query backend.
5. Secondary использует существующий блок **`ispf.variable-history.clickhouse.*`** и bootstrap схемы MergeTree.

## Конфигурация

```yaml
ispf:
  variable-history:
    store: jdbc
    dual-write-enabled: true
    clickhouse:
      url: http://localhost:8123
      database: ispf
      table: variable_samples
```

## Честность — Done / Partial / Gap

| Заявление | Статус | Заметки |
|-----------|--------|---------|
| Dual-write flag + primary JDBC / secondary CH | **Done** | |
| Hot path не блокируется отказом CH | **Done** (by design) | |
| Счётчик отказов secondary append | **Done** | `ispf.historian.dual_write.secondary_failures` |
| Catch-up **gauges** | **Done** | `…catchup.ranges`, `.oldest_age_ms` (возраст open range по sample clock, не CH-vs-PG lag), `.wal_bytes` |
| Опциональные Prometheus **alert rules** | **Done** (lab) | [`deploy/prometheus-ispf-alerts.yml`](../../../deploy/prometheus-ispf-alerts.yml) — оператор подключает `rule_files` |
| Повтор из WAL | **Готово** | Повторная отправка сохранившихся локальных записей |
| Восстановление из PostgreSQL | **Опционально** | Сверка открытых диапазонов с ClickHouse при потере WAL |
| Query cutover на CH | **Partial** | Reads остаются на JDBC до явного switch |

## Последствия

- Дублирование storage; мониторить failure counter + catch-up gauges (и optional Prometheus rules).
- Query migration — отдельный BL (optional read replica routing).
- `store=clickhouse` без dual-write — single-store; опциональный локальный [disk spool](../variable-history.md#disk-spool-sole-store-clickhouse) отдельно (`ispf.variable-history.spool`, выкл. по умолчанию).

См. [deployment](../deployment.md) § ClickHouse, [roadmap](../roadmap.md). Канон EN: [0035](../../en/decisions/0035-historian-dual-write.md).

## Восстановление после потери WAL

При двойной записи из PostgreSQL через JDBC задайте `ISPF_HISTORIAN_RECONCILE_ENABLED=true` на всех пишущих репликах во время согласованного перезапуска. Используйте единый часовой пояс, отдельный WAL на каждой реплике, общую БД PostgreSQL и одну таблицу ClickHouse с правами SELECT и INSERT. Не смешивайте режимы на разных узлах. По умолчанию работает восстановление из локального WAL.

За цикл обработчик пытается получить транзакционную блокировку PostgreSQL и выбирает один диапазон по очереди идентификаторов. Сравнение охватывает до 2 000 первичных строк с точностью до миллисекунды, включая время наблюдения, качество и оба поля значения. Полностью одинаковые измерения считаются одной записью. После вставки обработчик перечитывает ClickHouse и проверяет идентификатор и границы диапазона перед его изменением. Остатки WAL другой реплики сверяются и после закрытия диапазона.

Следите за `ispf.historian.dual_write.catchup.ranges`, `oldest_age_ms` и `wal_bytes`. Диапазон остаётся открытым, если истёк срок хранения, отсутствуют граничные записи, в ключе есть лишний разделитель, за одну миллисекунду получено более 2 000 строк или в окне ClickHouse более 4 000 различных строк. Сверка охватывает только индексированные интервалы и сохранившиеся записи WAL. Измерения, утраченные в обоих хранилищах, восстановить нельзя. При задержке видимости и одновременной записи возможны дубли. Проверьте нагрузку до внедрения, поскольку обработчик удерживает соединение с БД во время HTTP-запросов.

Границы диапазонов в `historian_catchup_ranges` теперь хранятся в UTC. Перед обновлением узлов с локальным часовым поясом, отличным от UTC, завершите обработку открытых диапазонов на старой версии или преобразуйте границы из исходного часового пояса в UTC при остановленных процессах записи. Для повторяющегося часа проверьте границы по первичным данным. Старые записи WAL не различают пустую строку и `null`. Новые записи сохраняют это различие.
