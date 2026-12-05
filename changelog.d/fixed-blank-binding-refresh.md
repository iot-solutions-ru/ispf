### Fixed

- **Blank SQL binding refresh** — a bundle `bindings[]` entry with `refresh` set to `""` or whitespace is stored as `on_schedule` and no longer warns `BINDING_REFRESH_MANUAL`. An omitted `refresh` and the exact token `refresh=manual` still warn. The check uses the same `normalizeRefreshMode` as save. `--strict` still does not turn the warning into an error.
