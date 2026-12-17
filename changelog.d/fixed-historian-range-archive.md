### Fixed

- **Historian reads** now return the newest points across JDBC and ClickHouse in chronological order. ClickHouse applies each time bound and the row limit in SQL.
- **Cold archive** now pages through large series within the configured sample budget. Exceeding either export budget marks the day incomplete. A truncated series is not published.
