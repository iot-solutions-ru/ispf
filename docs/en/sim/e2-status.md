> **Language:** Canonical English. Russian edition: [ru/sim/e2-status.md](../../ru/sim/e2-status.md).

# ISPF Sim E2 — product status (honest)

E2 builds on the **own DES kernel** (E1). No JaamSim dependency. No industry Java in `ispf-server`.

## Works now (in-repo product criteria)

| Area | What ships |
|------|------------|
| **Flow ↔ JSON** | `@ispf/sim-viz` round-trip keeps empty structural diff (`id`/`block`/`next`); Flow tab palette adds `KNOWN_BLOCKS` types; layout drag preserves non-string `next`. |
| **ABM v1 in DES** | `statecharts{}` compiled into `CompiledSimModel`; agents bind via `statechart` id; `Replication` attaches `StatechartRuntime` on create, steps on block `deliverMessage` / `postMessage` (and spontaneous). |
| **Networks** | `SimNetwork` Dijkstra + occupancy; JSON Schema for `nodes`/`segments`; path cache on `shortestPath`; unit tests. |
| **2D Run** | MoveTo/Transporter emit `poseTrace` + downsampled `animationFrames` into `entity_stats`; Run tab draws them with `SimCanvas2D` (live poses while job active, post-run playback). Multi-entity frames preserve `type`; Wagon entities can be filtered/styled (amber rects) via `stylePoseEntities` — **synthetic network coordinates**, not port telemetry. NMTP example sets `outputs.poseTrace: true`. |
| **3D beta** | `SimViewer3D` uses three.js WebGL (spheres); labeled **beta**; jsdom may report `beta-no-webgl`. **No 30fps claim in CI.** |
| **Interactive run** | `SimRunJobExecutor` registers `RunControl` per active run; REST `GET/POST/PUT /api/v1/sim/runs/{id}/control\|pause\|resume\|speed\|inspect` (ACL: read for control status, write for mutate — same pattern as cancel). Run tab calls those APIs. Live poses/inspect publish at most every ~250 ms wall-clock and only while `/control` is being polled (or inspect is set). |
| **Sim WebSocket (stub)** | Auth’d `/ws/sim` (same bearer/capability interceptors as `/ws/objects`) sends hello + optional one-shot `subscribe` snapshot from in-memory `SimRunSessionRegistry` after the same model **READ ACL / tenant scope** as REST `/control`. **REST `/control` polling remains primary** for live poses/control. |

## Still expert / lab (not auto-closed)

| Criterion | Honesty |
|-----------|---------|
| **Analyst ≤1h** | Expert-assisted onboarding is **not** auto-closed; no certification gate in this slice. |
| **GPU 30fps (2D 2000 / 3D 500)** | Libraries and viewers exist; CI/jsdom does **not** prove real-display 30fps. |
| **NMTP per-wagon** | Pose/animation frames are **synthetic network node coordinates** from MoveTo — not claimed as port telemetry wagon animation. Console can filter/style Wagon types along the network when attrs are present. |
| **CEL-rich statechart guards** | Guards evaluate via CEL when possible, else entity attribute truthiness; full expression UX is still lab. |
| **WebSocket continuous push** | `/ws/sim` is a **single-node stub** (hello + subscribe snapshot). No continuous pose stream; console keeps REST poll. |
| **`paceWallClock` acceleration** | With the interactive base delay of 1 ms, `speed > 1` truncates sleep to 0 — only slowdown inserts wall delay. Model time / KPIs are unchanged. |
| **Multi-node run control** | `SimRunSessionRegistry` is **single-node in-memory**. Control requests that land on another replica get 409 until affinity/sticky routing exists. Multi-node affinity remains harness/doc only. |

## CI coverage

| Suite | Where |
|-------|--------|
| `@ispf/sim-viz` vitest | `CI (pr-fast)` → `web-console` job when `apps/web-console/**` or `packages/ispf-sim-viz/**` change. |
| ABM + `RunControl` + networks + statechart bind | `:packages:ispf-plugin-sim:test` |
| Sim REST ACL (incl. pause/resume/speed/inspect) | `:packages:ispf-server:test` → `SimControllerAclTest` |

## Related docs

- E1 acceptance: `docs/en/sim/e1-acceptance-status.md`
- E3 experiments: `docs/en/sim/e3-status.md`
- ADR: `docs/en/decisions/0082-custom-des-sim-engine.md`, `0083-sim-model-v1-format.md`
