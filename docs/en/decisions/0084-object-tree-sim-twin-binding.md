# ADR-0084: Object-tree digital twins for sim live-state and bindings

## Status

**Accepted** (2026-12-16)

## Context

E5 live-state originally required the caller to POST a JSON `LiveStateSnapshot` and a mapping of `ObjectVariableSource(objectPath, variableName)` rows. That does not read the live ISPF object tree, does not bind model agents/resources to tree objects, and does not write results back.

Owner direction for NMTP per-unit equipment and E5: **individual equipment units are objects in the ISPF object tree** acting as digital twins; the sim kernel must interact with them (capacity / population from the tree, optional KPI write-back).

## Decision

1. **Server adapter:** `ObjectTreeLiveStateAdapter` (`com.ispf.server.sim`) implements `LiveStateAdapter`. It builds `LiveStateSnapshot` (`format: ispf-object-tree-snapshot-v1`) from the live tree via `ObjectManager` + ACL (`ObjectAccessService` / `VariableMemberAccessService`). Unreadable objects/variables are skipped — never cross-tenant.
2. **Mapping modes:**
   - **Explicit:** `{ objectPath, variableName }` rows.
   - **Selector:** `{ parentPath, objectType?, variableNames[], includeDescendants? }` — match children or descendants under a folder.
3. **Model binding (`treeBindings` in sim-model-v1):**
   - `resources[]` with `mode: unitsFromTree` — matched objects become units; pool `capacity` = unit count × `capacityPerObject` (optional `capacityParam`); stable unit id = object path (or last segment).
   - `agents[]` — matched objects become agent population rows with attrs from variables.
   - Expansion is pure (`TreeBindingExpander`); the server supplies ACL-filtered `MatchedTwinUnit`s.
4. **Write-back:** `treeBindings.writeBack` is **off by default**. When `enabled: true` (or REST forces enable), `ObjectTreeSimWriteBack` writes KPI / per-unit values onto designated variables after `requireWrite`. Failures become warnings.
5. **REST:** `POST /api/v1/sim/twin/pull`, `/twin/bind`, `/twin/write-back` (plus existing `/twin/map`).
6. **Honesty:** DES seize/release remains **pool**-shaped. Tree twins set capacity and carry per-unit metadata / write-back; they do **not** yet seize `crane-017` individually.

## Non-goals

- Scheduled / cron object-tree pull.
- Customer ERP adapters (SAP/1C/MTL) in `ispf-server`.
- Per-unit seize affinity in the DES kernel (future).

## Related

- [0083-sim-model-v1-format](0083-sim-model-v1-format.md)
- Schema: `packages/ispf-plugin-sim/src/main/resources/schema/sim-model-v1.schema.json` (`treeBindings`)
- Status: `docs/en/sim/e5-status.md`
- NMTP fixture: `examples/nmtp-sim/object-tree-fleet/`
