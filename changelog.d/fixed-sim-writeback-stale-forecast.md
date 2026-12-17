### Fixed

- Opt-in twin mixin write-back always refreshes `simForecastValue` (writes `0` when the selected forecast KPI is missing or non-finite), matching the hub mirror so a prior run’s forecast cannot stick beside a new run id.
