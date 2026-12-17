### Changed

- ISPF Sim: stream seeds use SHA-256 over UTF-8 stream name + master seed (ADR-0082); golden passport re-pinned. DES cross-checks vs SimPy/Salabim/JaamSim use independent RNGs and distinct salted seeds (Welch/CI/KS + analytical); same-stream ISPF reproducibility is labeled implementation-equivalence only. NMTP example parameters carry `source: SYNTHETIC` provenance; berth pool parameterized; ~300 fleet-scale generator under `examples/nmtp-sim/synthetic/`.
