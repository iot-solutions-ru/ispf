### Fixed

- Tabular XLSX import rejects zip entries that expand past 8 MB, more than 64 entries, and columns past 512 (or past Excel's XFD). A missing sheet name is an error. Duplicate CSV headers and rename collisions are reported. `horizonMinutes` on `POST /api/v1/sim/experiments` is capped at 366 days.
