# @ispf/sim-viz

Shared visualization utilities for **ISPF Sim** (web console today; hosted ui-packs later).

- Flow diagram conversion (`fromSimModel` / `toSimModel`) for `sim-model-v1` `flow[]` plus optional `diagramJson` layout.
- `SimCanvas2D` — Canvas2D entity positions for run previews.
- `SimViewer3D` — beta stub (no WebGL in this package yet).

This package is **not** JaamSim and does not embed JaamSim graphics.

## Consumers

- `apps/web-console` — Sim model editor Flow tab (`SimFlowEditor`).
- Future industry ui-packs — import the same helpers instead of copying cytoscape glue.

## Tests

```bash
npm install
npm test
```

Vitest runs in jsdom. FPS helpers report frame counts but **do not** gate 2D 2000@30fps or 3D 500@30fps — see `docs/en/sim/e2-status.md`.
