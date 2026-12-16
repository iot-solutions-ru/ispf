### Changed

- Пробелы приёмки ISPF Sim Э1: паспорта поглощённых Transporter/Batch и сброс на горизонте (только паспорт — без release/grantWaiters; live/queue/KPI снимаются до сброса); §5 DES в pr-fast через `:packages:ispf-plugin-sim:test` + SimPy/Salabim (`ISPF_DES_CROSSCHECK=1`; по пять моделей + Welch/95% ДИ + KS D; зонд JaamSim с тегом, `HeadlessException` / `-headless -batch`); χ² `empirical_discrete` и независимость потоков; SLO НМТП 5 с/30 с; синтетический 7‑дневный hist на реальном `sim-model-historical.json` против агрегата НМТП ≤10%. Полный DES по-прежнему ниже 1e6 событ./с.
