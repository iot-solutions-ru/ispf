# ISPF Sim E2 — foundation status (honest)

E2 builds on the **own DES kernel** (E1). No JaamSim dependency. No industry Java in `ispf-server`.

## Implemented in this foundation

| Area | What ships |
|------|------------|
| **Schema** | `sim-model-v1` optional `diagramJson`, `statecharts`, `scenarios[]` (JSON Schema + validator allow-list). |
| **ABM v1 (Java)** | `Statechart`, `AgentMailbox`, `SimMessage`, `StatechartRuntime` with unit tests (message transition, guard defer, unmatched drop, spontaneous non-consume). Deferred mailbox head (type matched, guard failed) blocks later messages until the guard passes — intentional E2 semantics. |
| **Run controls (engine)** | `RunControl` pause **between** events; cancel exits a paused await; tests assert `resultsHash` unchanged with speed=1 and pause/resume at boundaries. |
| **@ispf/sim-viz** | Flow round-trip (`fromSimModel` / `toSimModel`, preserves non-string `next` on layout drag), `SimCanvas2D`, `SimViewer3D` stub, vitest. |
| **Web console** | `SimModelEditorPanel` tabs: JSON / Flow (`SimFlowEditor` + cytoscape) / Run (local pause/speed/inspect stubs; button labels are actions). |

## Not claimed / not done

| Criterion | Honesty |
|-----------|---------|
| **Analyst ≤1h** | Expert-assisted onboarding is **not** auto-closed; no certification gate in this slice. |
| **NMTP per-wagon animation** | Not claimed until telemetry + viz are wired end-to-end. |
| **2D 2000 entities @ 30fps** | `measureFps` exists; jsdom/CI does **not** prove 30fps on real canvas. |
| **3D 500 entities @ 30fps** | `SimViewer3D` is a **beta stub** without WebGL. |
| **Live interactive DES from UI** | Run tab controls are **local React state** only; REST/WebSocket stepping not wired. |
| **Statecharts in DES loop** | ABM runtime is library + tests; not yet bound to `Replication` entity types. |
| **CEL/expression guards on statecharts** | Guards are string predicates in tests; expression engine binding is future work. |
| **paceWallClock / InteractiveClock** | Present for E3 interactive viewers; **not** called by the E2 DES event loop. |

## CI coverage

| Suite | Where |
|-------|--------|
| `@ispf/sim-viz` vitest | `CI (pr-fast)` → `web-console` job when `apps/web-console/**` or `packages/ispf-sim-viz/**` change (`npm ci` + `npm test` in the package). |
| ABM + `RunControl` | Backend `:packages:ispf-plugin-sim:test` via `packages/ispf-plugin-*/**` path filter. |

## Related docs

- E1 acceptance: `docs/en/sim/e1-acceptance-status.md`
- ADR: `docs/en/decisions/0082-custom-des-sim-engine.md`, `0083-sim-model-v1-format.md`
