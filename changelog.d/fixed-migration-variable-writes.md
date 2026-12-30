### Fixed

- **Migration writes** — Writing a migration `dataSourcePath` that does not name an existing data source is HTTP 400, and the previous path stays. Writing `sql` that creates a reserved platform table is HTTP 400, and the previous SQL stays. A blank `version` is HTTP 400; a missing version on create is still stored as `1.0.0`. Creating a migration whose `scriptId` sanitizes to a path already owned by a different `scriptId` is HTTP 400, and the stored script id, version, and SQL stay. The same `scriptId` may still update its own migration.
