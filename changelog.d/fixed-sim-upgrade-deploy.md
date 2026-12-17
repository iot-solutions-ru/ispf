### Fixed

- **Sim Excel export** — `GET /api/v1/sim/runs/{id}/export.xlsx` writes the pose trace and animation frames as rows on their own sheets. A value longer than Excel's 32,767-character cell limit is truncated and marked, so a long run no longer fails with HTTP 409.
- **Sim model folder on upgraded databases** — Startup creates `root.platform.sim-models` when `root.platform` already exists. A fresh install already had the folder. An upgrade did not, so a bundle that contains sim models failed until the folder was created by hand.
- **NMTP example bundles** — `examples/nmtp-sim/bundle.json` uses version `0.1.0`. Bundle versions are strict `MAJOR.MINOR.PATCH`; `0.1.0-e1` is rejected. The inlined sim model matches `examples/nmtp-sim/sim-model.json`. The population fleet bundle version is `1.0.0`.
- **Web console build** — Release, CI, nightly, cluster load, live end-to-end, and the console build scripts install `@ispf/sim-viz` dependencies before building the web console, so the `three` module resolves.
