# 3D asset pack (E4 skeleton)

Minimal **glTF** teaching assets for the optional `SimViewer3D.loadGltf` path in `@ispf/sim-viz`.

| File | Role |
|------|------|
| `pack.manifest.json` | Pack identity + asset inventory (`certified: false`) |
| `models/cube.gltf` | Embedded unit-cube glTF (no external `.bin`) |

## Viewer wiring

```ts
import { SimViewer3D } from "@ispf/sim-viz";

const viewer = new SimViewer3D();
viewer.create(container);
const ok = await viewer.loadGltf("/path/or/url/to/cube.gltf");
// ok === false when WebGL is unavailable or GLTFLoader cannot be imported
```

`loadGltf` dynamically imports `three/addons/loaders/GLTFLoader.js` when present. CI/jsdom typically has no WebGL — the method returns `false` without throwing.

## Honesty

- Skeleton only — **not** a certified industry / SCADA 3D pack.
- Ship the cube so the loader path is real; do not claim art direction or plant fidelity.
- Marketplace listing for this pack is out of scope for E4 (see `docs/en/sim/e4-status.md`).
