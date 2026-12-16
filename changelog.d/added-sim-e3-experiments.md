### Added

- ISPF Sim **E3 experiments**: `ExperimentSpec` / `ExperimentRunner` (Monte Carlo, OFAT, CRN paired compare, `useParallel` on a dedicated bounded pool with cancel), real `OptimizerApi` (GRID + GA + basic diagonal CMA-ES) and `CalibrationApi` (MLE/LSQ for normal/exponential on synthetic samples), `sim_experiment` jobs for monte-carlo / sensitivity / crn-compare / **optimizer** (REST enqueues only), calibration REST. Honest limits: `docs/en/sim/e3-status.md` (32-core lab efficiency not claimed).
