# ISPF Sim system dynamics (E6)

Starter `sim-model-v1` documents that exercise the optional `systemDynamics` block.

| File | Intent |
|------|--------|
| [`sim-model.json`](sim-model.json) | Hybrid DES + SD: Source → Delay → Sink with RK4 inventory/backlog and `desCoupling.onSink` |
| [`sim-model-pure.json`](sim-model-pure.json) | Pure SD (no `flow[]`): exponential growth under RK4 to the horizon |

Honest scope: [`docs/en/sim/e6-status.md`](../../docs/en/sim/e6-status.md).

Compile / smoke: `SimSdCompileTest` in `ispf-plugin-sim`.
