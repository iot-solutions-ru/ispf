### Added

- Sim E5 gap: `WarmStartCollisionMode` (`CARRY_WINS` default / `LIVE_WINS` via `preferLive` or `warmStartCollision`) on rolling-horizon warm-start overlay; `LiveStateAdapter` SPI + `SyntheticLiveStateAdapter`; REST/agent schema wired. Honest status: `docs/en/sim/e5-status.md`.
- Sim E6 gap: `AdaptiveRk4Integrator` (step-doubling) + schema `adaptive-rk4`; `desCoupling.onStateTransition` ABM auto-coupling through `HybridSdBridge` in `Replication`; `SdCalibration` trajectory LSQ (distinct from E3 dist MLE) with optional `POST /api/v1/sim/experiments/sd-calibration`. Harnesses: `tools/sim/e3-scaling-harness.sh`, `tools/sim/e1-two-host-golden-harness.sh` (second host not available — placeholders). Status: `docs/en/sim/e6-status.md`.
