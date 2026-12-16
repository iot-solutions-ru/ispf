### Added

- ISPF Sim **E3 experiments**: `ExperimentSpec` / `ExperimentRunner` (Monte Carlo, OFAT, CRN paired compare, `useParallel` ForkJoin fan-out with cancel), real `OptimizerApi` (GRID + GA + basic diagonal CMA-ES) and `CalibrationApi` (MLE/LSQ for normal/exponential on synthetic samples), `sim_experiment` jobs, REST monte-carlo / sensitivity / crn-compare / optimizer / calibration. Honest limits: `docs/en/sim/e3-status.md` (32-core lab efficiency not claimed).
