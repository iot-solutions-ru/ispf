# ISPF Sim E5 — digital twin connector status (honest)

E5 adds **library-level** digital-twin hooks in `ispf-plugin-sim` (`com.ispf.plugin.sim.twin.*`): live-state mapping, rolling-horizon scheduling stubs, and a MES plan/fact comparison interface. **No industry Java** is added to `ispf-server` core.

## Implemented in this foundation

| Area | What ships |
|------|------------|
| **Live-state connector** | `LiveStateSnapshot`, `LiveStateMapper`, `LiveStateConnector` — parse object-tree or table snapshot JSON → `params` + store `initState` for `Replication#run`. |
| **Rolling horizon** | `RollingHorizonPlan`, `RollingHorizonWindow`, `RollingHorizonRunner` — window schedule, per-window forecast re-seed, optional live-state hook per index. |
| **Plan/fact stub** | `PlanFactKpiComparator` + `DefaultStub`; doc `docs/en/sim/mes-plan-fact-compare-stub.md`. |
| **Tests** | `LiveStateMapperTest`, `RollingHorizonPlanTest`, `PlanFactKpiComparatorTest`. |

## Not claimed / not done

| Topic | Honesty |
|-------|---------|
| **Customer ERP adapters** | **Not claimed.** Snapshots are caller-supplied JSON; no SAP/1C/MTL drivers in core. |
| **AI agent tools** | **Not claimed.** No new MCP/agent tools for twin sync or plan/fact in this slice. |
| **Completeness** | This report is **library-level** only — production digital-twin loops need application bundles, historians, and ops runbooks. |
| **Live object-tree pull** | No scheduled ISPF job polls the object tree; integrators fetch snapshots and call the library. |
| **Horizon ↔ wall clock** | Window offsets are model minutes, not calendar sync with MES shifts. |
| **REST endpoints** | No new `/api/v1/sim/twin/*` routes; E5 is embeddable Java first. |
| **Certified twin accuracy** | Mapping rules are integrator-defined; no validation against a reference plant. |

## Related

- E4 libraries: `docs/en/sim/e4-status.md`
- Plan/fact stub: `docs/en/sim/mes-plan-fact-compare-stub.md`
- E3 experiments: `docs/en/sim/e3-status.md`

## Library-first usage

```java
LiveStateConnector connector = LiveStateConnector.fromMappingDocument(mappingDoc);
var inputs = connector.connect(snapshotDoc);
model.run(seed, inputs.params(), inputs.initState(), cancel);

RollingHorizonPlan plan = RollingHorizonPlan.fromDocument(planDoc);
new RollingHorizonRunner(model).run(plan, idx -> inputs, cancel);
```