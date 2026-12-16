### Changed

- ISPF Sim Э1 acceptance gaps: passports for Transporter/Batch absorbed followers and horizon flush (passport-only; live/queue/KPI snapshotted first); §5 DES cross-check in pr-fast via `:packages:ispf-plugin-sim:test` + SimPy/Salabim (`ISPF_DES_CROSSCHECK=1`); opt-in JaamSim five-model headless KPI gate (`ISPF_JAAMSIM_DES=1`, JDK 17–21 subprocess — empty `.rep` on JDK 25); pinned golden `resultsHash` (3 same-JVM runs; two-host via artifact, not claimed from one runner); SYNTHETIC NMTP hist ≤10%; full-DES throughput still TARGET_MISS below 1e6 evt/s.
