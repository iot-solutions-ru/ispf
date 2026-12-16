# ISPF Sim E2 — foundation status (honest)

E2 builds on the **own DES kernel** (E1). No JaamSim dependency. No industry Java in `ispf-server`.

## Implemented in this foundation

| Area | What ships |
|------|------------|
| **Schema** | `sim-model-v1` optional `diagramJson`, `statecharts`, `scenarios[]` (JSON Schema + validator allow-list). |
| **ABM v1 (Java)** | `Statechart`, `AgentMailbox`, `SimMessage`, `StatechartRuntime` with unit tests (message transition, guard no-op). |
| **Run controls (engine)** | `RunControl` + `InteractiveClock`; `Replication` honors pause **between** events; tests assert `resultsHash` unchanged with speed=1 and pause/resume at boundaries. |
| **@ispf/sim-viz** | Flow round-trip (`fromSimModel` / `toSimModel`), `SimCanvas2D`, `SimViewer3D` stub, vitest. |
| **Web console** | `SimModelEditorPanel` tabs: JSON / Flow (`SimFlowEditor` + cytoscape) / Run (local pause/speed/inspect stubs). |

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

## Related docs

- E1 acceptance: `docs/en/sim/e1-acceptance-status.md`
- ADR: `docs/en/decisions/0082-custom-des-sim-engine.md`, `0083-sim-model-v1-format.md`