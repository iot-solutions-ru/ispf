> **Language:** Canonical English. Russian edition: [ru/sim/README.md](../../ru/sim/README.md).

# ISPF Sim — documentation index

ISPF Sim is the platform’s first-party discrete-event simulation feature (`sim-model-v1`). It is **part of ISPF**, not a detachable desktop app: runs go through platform jobs, the object tree, ACL/tenant isolation, events, bundles, and the Web Console.

## Start here

| Audience | Guide |
|----------|--------|
| Analysts / planners | [Analyst guide](analyst-guide.md) |
| Solution / bundle authors | [Bundle author guide](bundle-author-guide.md) |
| Integrators / platform engineers | [Platform integration](platform-integration.md) |
| REST / BFF / events | [API reference](api-reference.md) |
| Model authors | [Kernel extensions](kernel-extensions.md) |
| Operator UI | [UI kit](ui-kit.md) |

## Architecture decisions

| ADR | Topic |
|-----|--------|
| [0082](../decisions/0082-custom-des-sim-engine.md) | Own DES kernel, `SimObjectAccess`, `PlatformJobExecutor`, no platform bypasses |
| [0083](../decisions/0083-sim-model-v1-format.md) | `sim-model-v1` schema: `bindings`, `population`, `writeBack` |

## Stage status (honest)

| Stage | Doc |
|-------|-----|
| Э1 acceptance | [e1-acceptance-status.md](e1-acceptance-status.md) |
| Э2 viz / ABM | [e2-status.md](e2-status.md) |
| Э3 experiments | [e3-status.md](e3-status.md) |
| Э4 libraries | [e4-status.md](e4-status.md) |
| Э5 digital twin / platform integration | [e5-status.md](e5-status.md) |
| Э6 system dynamics | [e6-status.md](e6-status.md) |
| Validation plan | [validation-plan.md](validation-plan.md) |
| SimPy/Salabim cross-check (test-side) | [crosscheck-simpy-salabim.md](crosscheck-simpy-salabim.md) |
| MES plan/fact stub | [mes-plan-fact-compare-stub.md](mes-plan-fact-compare-stub.md) |

## Hard rules (acceptance)

1. **Tree is the live-state source** — PlatformRef, Object Query, and history via `SimObjectAccess`. No parallel JSON snapshot channel into the engine.
2. **No direct `ObjectManager`** from sim integration code — use `SimObjectAccess` (ACL + tenant).
3. **Results are platform-visible** — SIM_MODEL hub variables + automation events; `sim_*` tables are storage of record.
4. **Jobs** — `PlatformJobExecutor` only (`sim_run`, `sim_experiment`).
5. **DEVICE** is never a twin host or write-back target ([0060](../decisions/0060-solution-authoring-constraints.md)).

Learning hub entry: [How ISPF works](../learn.md).
