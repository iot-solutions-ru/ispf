### Added

- Optional PostgreSQL-to-ClickHouse reconciliation for indexed historian gaps after local WAL loss. See ADR-0035 for rollout and limitations.

### Changed

- All nodes now store `historian_catchup_ranges` bounds in UTC, even when reconciliation is disabled. Before upgrading a non-UTC deployment, drain open ranges on the old version or stop writes and convert the bounds from the original time zone to UTC. Upgrade all writers together. See ADR-0035 for verification steps.
