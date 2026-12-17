### Добавлено

- Эксперименты ISPF Sim **Э3**: библиотека (`ExperimentRunner`, CRN, `useParallel` на отдельном ограниченном пуле), реальные `OptimizerApi` (GRID + GA + базовый диагональный CMA-ES) и `CalibrationApi` (MLE/LSQ по синтетике), jobs `sim_experiment` для monte-carlo / sensitivity / crn-compare / **optimizer** (REST только ставит в очередь), REST calibration. Ограничения — `docs/ru/sim/e3-status.md` (КПД 32-ядерной лаборатории не заявлено).
