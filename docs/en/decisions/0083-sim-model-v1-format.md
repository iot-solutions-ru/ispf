# ADR-0083: sim-model-v1 declarative format

## Status

**Proposed** (2026-12-16)

## Context

ISPF Sim needs a strict, AI-friendly, versioned model document stored on `SIM_MODEL` objects and shipped in application bundles. Same design pressure as `workflow-v1` / `mimic-v1` and ADR-0060 authoring errors.

## Decision

1. **Format id:** `"format": "sim-model-v1"`. SemVer of a concrete model is `"version"`.
2. **Schema:** JSON Schema at `packages/ispf-plugin-sim/src/main/resources/schema/sim-model-v1.schema.json` (also copied/referenced for MCP later as `contextpack://sim-model-schema`). Unknown fields are errors.
3. **Validation errors:** `{ "code", "path", "hint", "docRef" }` (ADR-0060 style).
4. **Sections (MVP):** `time`, `parameters`, `inputs`, `distributions`, `resources`, `agents`, `networks`, `calendars`, `flow` (blocks + links), `init`, `outputs`.
5. **Expressions:** CEL strings; compiled once by `SimModelCompiler` using `ExpressionEngine`.
6. **Storage:** object variable `modelJson` (string) on `SIM_MODEL`; bundle `simModels[]` upserts objects + document. `simModels[].parentPath` is honoured (default `root.platform.sim-models`).
7. **Model fingerprint:** `modelSha256` is SHA-256 of **canonical JSON** of the validated document (sorted object keys). It is not a content-address of an opaque blob alone — document edits change the hash even when id/version stay put.
8. **Init:** `init.map` entries like `{ "target": "stackW1.tons", "value": 5000 }` seed store levels at replication start; run-time `initState` overrides compiled init.
9. **Resource capacity params:** `resources[].capacity: "param.craneCount"` binds capacity to a named parameter (overridable per run); legacy `{id}Count` param names remain as a fallback.
10. **Format migrations:** ship with the engine when `sim-model-v2` appears; Э1 has only v1.

## Non-goals (Э1)

- Visual editor round-trip guarantees (Э2).
- Full AnyLogic block parity.
- Live-state connector completeness (Э5) — `init.from=table|params` only in MVP; `live` may be declared but is not fully wired.

## Related

- [0082-custom-des-sim-engine](0082-custom-des-sim-engine.md)
- Schema: `packages/ispf-plugin-sim/src/main/resources/schema/sim-model-v1.schema.json`
