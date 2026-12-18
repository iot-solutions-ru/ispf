# ADR-0035: Historian dual-write (PostgreSQL + ClickHouse)

## Status

**Accepted** (2026-07-06) — intentional **best-effort secondary**; not a certified two-phase commit.

## Context

Historian writes to PostgreSQL/Timescale by default (`ispf.variable-history.store=jdbc`). ClickHouse is already supported as the **sole** store (`store=clickhouse`) for high-throughput deployments ([0017-telemetry-ingest-pipeline](0017-telemetry-ingest-pipeline.md)).

Operators need a migration path: **OLTP-consistent reads from PostgreSQL**, analytics/long retention in ClickHouse without cutover risk (BL-116).

## Decision

1. Flag **`ispf.variable-history.dual-write-enabled=true`** when **`store=jdbc`** (default).
2. **`DualWriteVariableHistoryWriteStore`** (@Primary): JDBC primary + best-effort ClickHouse secondary.
3. Secondary failures **log + swallow** — do **not** block the telemetry hot path. This is an explicit tradeoff, not an oversight.
4. **Reads** remain on JDBC (`JdbcVariableHistoryQueryStore`) until an explicit query-backend switch.
5. Secondary uses existing block **`ispf.variable-history.clickhouse.*`** and MergeTree schema bootstrap.

### Honesty — Done / Partial / Gap

| Claim | Status | Notes |
|-------|--------|-------|
| Dual-write flag + primary JDBC / secondary CH | **Done** | |
| Hot path never blocked by CH failure | **Done** (by design) | |
| Secondary append **failure** counter | **Done** | `ispf.historian.dual_write.secondary_failures` increments once per failed ClickHouse append after the JDBC primary succeeds. |
| Catch-up **gauges** | **Done** | `ispf.historian.dual_write.catchup.ranges`, `.oldest_age_ms` (sample-clock age of the oldest open catch-up range — not CH-vs-PG lag), `.wal_bytes` (snapshot after failure/replay) |
| Optional Prometheus **alert rules** | **Done** (lab) | [`deploy/prometheus-ispf-alerts.yml`](../../../deploy/prometheus-ispf-alerts.yml) — dual-write catch-up + sole-store spool + binding stop-loss; operator must wire `rule_files` |
| Automatic WAL replay | **Done** | Retries surviving local samples after a secondary outage |
| PostgreSQL backfill | **Opt-in** | Reconciles indexed windows against the dual-write ClickHouse target even when the local WAL is gone |
| Query cutover to CH | **Partial** / separate BL | Reads stay JDBC until switched |

Do **not** claim “strong consistency across PG and CH” or “zero sample loss on secondary” from dual-write alone. Full DR tiers: [0068](0068-backup-and-dr.md).

## Configuration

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

## Consequences

- Duplicate storage; monitor failure counter + catch-up gauges (and optional Prometheus rules).
- Query migration — separate BL (optional read replica routing).
- `store=clickhouse` without dual-write — still single-store mode; optional local [disk spool](../variable-history.md#disk-spool-sole-store-clickhouse) is separate (`ispf.variable-history.spool`, off by default).

See [deployment](../deployment.md) § ClickHouse, [roadmap](../roadmap.md).

## Related

- [0016-clickhouse-event-journal](0016-clickhouse-event-journal.md) — ClickHouse event journal (**0016a**)
- [0017-telemetry-ingest-pipeline](0017-telemetry-ingest-pipeline.md) — historian stores
- [0068-backup-and-dr](0068-backup-and-dr.md) — T3 historian backup honesty
- [clickhouse-prod-playbook](../clickhouse-prod-playbook.md)

## Recovery after WAL loss

For PostgreSQL JDBC dual-write, set `ISPF_HISTORIAN_RECONCILE_ENABLED=true` on all writers during a coordinated restart. Use a common time zone, a separate local WAL per replica, a shared PostgreSQL database and the same ClickHouse target with SELECT and INSERT access. Do not mix with legacy replay workers. Leave the flag off for WAL-only recovery.

Each scheduled pass tries a transaction-scoped PostgreSQL advisory lock, selects one indexed series by rotating row ID and compares up to 2,000 primary rows at millisecond precision. Equality includes observed time, quality and both value fields. Identical measurements count as one. The worker reads back inserts before advancing the original range and checks its identity and bounds. A surviving local WAL can also drain after a peer repairs the shared range.

Monitor `ispf.historian.dual_write.catchup.ranges`, `oldest_age_ms` and `wal_bytes`. Investigate persistent ranges for expired or missing source endpoints, ambiguous keys with extra pipe characters, over 2,000 rows in one millisecond or over 4,000 distinct secondary rows per window. These cases stay open. Only indexed windows and surviving WAL entries are covered. Rows missing from both stores cannot be inferred. Delayed visibility and concurrent live writes may still cause duplicates. Benchmark before rollout because recovery holds a database connection during HTTP requests.

Range bounds in `historian_catchup_ranges` now use UTC. Before upgrading non-UTC deployments, drain outstanding ranges on the old version or stop writers and convert bounds from their original time zone to UTC. Verify ambiguous repeated hours against primary samples. Legacy WAL entries cannot distinguish empty text from null. New entries preserve the distinction.
