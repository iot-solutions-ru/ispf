# @ispf/sim-viz

Shared visualization utilities for **ISPF Sim** (web console today; hosted ui-packs later).

- Flow diagram conversion (`fromSimModel` / `toSimModel`) for `sim-model-v1` `flow[]` plus optional `diagramJson` layout; `BLOCK_PALETTE` / structural diff helpers.
- `SimCanvas2D` — Canvas2D entity positions for run previews (circle/rect shapes); `framesFromEntityStats` for pose/animation playback; `stylePoseEntities` styles/filters Wagon types along multi-entity network frames (synthetic coords).
- `SimViewer3D` — **beta** three.js WebGL viewer (simple spheres). No 30fps claim in CI.

This package is **not** JaamSim and does not embed JaamSim graphics.

## Consumers

- `apps/web-console` — Sim model editor Flow / Run tabs.
- Future industry ui-packs — import the same helpers instead of copying cytoscape glue.

## Tests

```bash
npm install
npm test
```

Vitest runs in jsdom. FPS helpers report frame counts but **do not** gate 2D 2000@30fps or 3D 500@30fps — see `docs/en/sim/e2-status.md`.
