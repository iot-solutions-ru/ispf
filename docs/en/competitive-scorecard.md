# ISPF competitive scorecard (BL-189)

> **Status:** Stable — Code-verified readiness. Hub: [doc-status.md](doc-status.md).

Public readiness matrix for Phases 25–33 (see unified [roadmap](roadmap.md)).

**Version pin (do not conflate):**

| Pin | Meaning |
|-----|---------|
| **0.9.207** | **Full competitive audit 2026-09-09** — scores and evidence tables below. Lab evidence folded; field/OT/MES honesty preserved. |
| **0.9.102** | Prior full code audit (July 2026). Historical baseline; superseded by this audit. |
| **0.9.206** | Prior demostand pin (migration scope). **Not** a scored matrix. |

**Current `main`:** **1.0.0** (2026-11-16, first stable tag). The scored matrix stays the 0.9.207 audit. **Not** a re-scored matrix; do not treat 1.0.0 as a new pin.

**Current column:** **Code verified** — evidence from `main` source, tests, and dated lab archives at audit pin **0.9.207** (2026-09-09).

Scale **1–10** vs leading platforms: Ignition, Kepware/KEPServerEX, OSIsoft PI, Siemens Opcenter, Tulip, mature context-tree IIoT platforms.

| # | Dimension | Baseline (Phase 24) | **Code verified (0.9.207)** | Target | Phase / BL |
|---|-----------|:-------------------:|:---------------------------:|:------:|------------|
| 1 | Unified data model (object tree) | 9.0 | **8.5** | **10** | [roadmap](roadmap.md#phase-25--ot-trust), [roadmap](roadmap.md#phase-29--mes-platform), [roadmap](roadmap.md#phase-30--automation-depth) — BL-164…168, BL-173 |
| 2 | SCADA / HMI / mimics | 7.0 | **8.0** | **10** | [roadmap](roadmap.md#phase-26--hmi-excellence) — BL-146…152 |
| 3 | OT/IT connectivity (drivers.md) | 6.0 | **7.0** | **10** | [roadmap](roadmap.md#phase-25--ot-trust) — BL-140…145; BL-191 honesty Done |
| 4 | Historian / time-series | 7.0 | **9.5** | **10** | [roadmap](roadmap.md#phase-28--historian-at-scale) — BL-159…163; [roadmap](roadmap.md#phase-33--analytics-platform-af-capable) BL-200…210 |
| 5 | Automation / alarms | 7.5 | **7.5** | **10** | [roadmap](roadmap.md#phase-27--enterprise-security), [roadmap](roadmap.md#phase-30--automation-depth) — BL-153…157, BL-171…174 |
| 6 | Workflow / BPMN | 6.5 | **7.5** | **10** | [roadmap](roadmap.md#phase-30--automation-depth) — BL-176 |
| 7 | MES / ISA-95 | 5.5 | **6.5** | **10** | [roadmap](roadmap.md#phase-29--mes-platform) — BL-164…170 |
| 8 | Low-code velocity | 8.0 | **8.0** | **10** | [roadmap](roadmap.md#phase-26--hmi-excellence), [roadmap](roadmap.md#phase-31--ai-autopilot) — BL-146…152, BL-177…180 |
| 9 | AI-assisted development | 9.0 | **9.0** | **10** | [roadmap](roadmap.md#phase-31--ai-autopilot) — BL-177…182 |
| 10 | Security / RBAC / tenancy | 6.5 | **8.5** | **10** | [roadmap](roadmap.md#phase-27--enterprise-security) — BL-153…157 |
| 11 | Deploy / scale / edge | 8.0 | **7.5** | **10** | [roadmap](roadmap.md#phase-25--ot-trust), [roadmap](roadmap.md#phase-28--historian-at-scale), [roadmap](roadmap.md#phase-32--ecosystem--market) — BL-144…145, BL-186…187 |
| 12 | Ecosystem / marketplace | 4.0 | **6.5** | **10** | [roadmap](roadmap.md#phase-32--ecosystem--market) — BL-183…185 |
| 13 | Documentation / DX | 9.0 | **8.5** | **10** | [roadmap](roadmap.md#phase-32--ecosystem--market) — BL-189, BL-190 |
| 14 | Stack modernity | 9.0 | **9.5** | **10** | maintain — Spring Boot 4, React 19, NATS, ClickHouse option |

**Overall (code verified): ~8.0/10** — simple mean of the 14 dimensions above (sum 112.0 / 14).

### Audit 2026-09-09 — score deltas vs 0.9.102

| # | Dimension | 0.9.102 | **0.9.207** | Why |
|---|-----------|:-------:|:-----------:|-----|
| 2 | SCADA / HMI | 7.5 | **8.0** | Demostand live FPS + unmocked 500-el; lab CDP **2h + 8h** offline (**P-HMI-8H**). An on-site tablet soak (**P-HMI-FIELD**) is arranged with a named site. |
| 4 | Historian | 7.0 | **9.5** | Enterprise L **Lab PASS** 2026-09-05 (50k history-enabled + ≥1B CH + multi-tag p95≈49 ms). Honesty: synthetic CH fill; demostand remains a small site. Flagship stores: **jdbc** + **ClickHouse**. Cassandra/Scylla stays **experimental** (0025b). |
| 10 | Security / RBAC | 8.0 | **8.5** | Fold trusted-channel/OQ residual + PostgreSQL RLS Done. A third-party pen-test (**G-01**) is arranged on request. WebAuthn is planned (BL-194). |
| 11 | Deploy / scale / edge | 7.0→7.5* | **7.5** | Fold Phase 32 Helm/ARM/MoM post-audit delta into top matrix (*evidence table already had 7.5). |
| 12 | Ecosystem / marketplace | 5.0→6.5* | **6.5** | Fold Marketplace GA + CI catalog gate (*evidence table already had 6.5). |
| 3 | OT/IT | 7.0 | **7.0** | Lab catalog is closed. A plant run is arranged on request. The lab catalog is not an OT 10/10 score. |
| — | MES / AI / BPMN / others | — | unchanged | No new leadership-bar proof. |

**Prior post-audit notes (Jul–Aug 2026)** are absorbed into this matrix. Program wave 8 (~9.8) remains **retracted**.

---

## Definition of done (10/10 overall)

From [roadmap](roadmap.md) (Phases 25–33 / DoD). Status on **0.9.207**:

| Criterion | Status |
|-----------|--------|
| All **14 dimensions ≥9.5**, none ≤8 (BL-189) | **Not met** — code verified mean ~8.0; dims ≤8 remain (OT, alarms, BPMN, MES, deploy, ecosystem) |
| Agent regression **≥95% green** with live LLM (BL-178) | **Met** — full live suite `AGENT_LIVE_SUITE_MODE=full` via `run-live-suite.sh`: **52/52 @100%** (`build/agent-regression/live-suite-results.json`, ~2026-07-18/19). Nightly CI still **platform** mode. |
| Marketplace GA checklist complete (BL-183) | **Met** — browse/install/sign/version + honest partner multi-endpoint + CI catalog gate; Partner Portal external |
| Competitive scorecard published per release (BL-189) | **Met** — this document |

---

## Code audit evidence (0.9.207)

Evidence classes: **REAL** (runtime + tests / dated lab), **PARTIAL** (core works, known gaps), **STUB** (explicit placeholder in source).

| # | Dimension | Score | Assessment | Key evidence |
|---|-----------|:-----:|---------|--------------|
| 1 | Unified data model | 8.5 | **REAL** | Object tree, CEL, blueprints; `AlertRuleListener` → `AlertRuleService`; correlators in `EventCorrelatorService` |
| 2 | SCADA / HMI | 8.0 | **PARTIAL** | `ispf-pid-v1` `totalSymbols: 218`; `ScadaMimicEditor.tsx`; camera picture is the camera or gateway page or stream (MJPEG, HLS, WebRTC) in an `html-snippet` iframe or a ui-pack — `onvif` / `rtsp` / `camera-ai` describe and control the camera and do not draw it; demostand FPS [`hmi-fps/2026-09-04-…ui-pump-station`](../evidence/hmi-fps/2026-09-04-ispf-vps-0.9.207-ui-pump-station.json); unmocked 500-el [`…hmi-stress-500`](../evidence/hmi-fps/2026-09-04-ispf-vps-0.9.207-hmi-stress-500.json) (~47 FPS median); lab offline **2h** + **8h** CDP [`hmi-offline/…`](../evidence/hmi-offline/). An on-site tablet soak is arranged with a named site (**P-HMI-FIELD**) |
| 3 | OT/IT drivers | 7.0 | **PARTIAL** | Catalog closed in the lab, Waves 1–11 (**162/162**); BL-191 honesty Done; TOP-20 fixtures **14/20**; BL-140 lab pilots recorded ([ot-trust](../evidence/ot-trust/)). A plant check is arranged with the field playbook. DNP3 latch/analog write is shipped; pulse / trip-close / full control profile is on the plan |
| 4 | Historian | 9.5 | **REAL (lab SLO)** | JVM gates PASS ([`historian-scale/2026-09-04-jvm-…`](../evidence/historian-scale/2026-09-04-jvm-analytics-scale-gate.md)); Enterprise L lab ([`2026-09-05-lab-192.168.100.10-enterprise-l.md`](../evidence/historian-scale/2026-09-05-lab-192.168.100.10-enterprise-l.md)): 50k history-enabled + ≥1B CH + multi-tag p95≈49 ms. **Honesty:** synthetic CH fill; demostand is not the L catalog. Flagship path is **jdbc + ClickHouse**; **Scylla/Cassandra stays experimental** and does not store sample quality. jdbc and ClickHouse quality round-trips are in place (ADR-0074; ClickHouse Testcontainers is opt-in, not default CI). Score stays 9.5 |
| 5 | Automation / alarms | 7.5 | **PARTIAL** | Alert rules + correlators **REAL**; alarm shelving approval **persisted** (BL-158) |
| 6 | Workflow / BPMN | 7.5 | **REAL** | `WorkflowEngineSubProcessTest`, `WorkflowEngineMessageTest`; not full BPMN 2.0; **P-BPMN** parked |
| 7 | MES / ISA-95 | 6.5 | **PARTIAL** | Marketplace `mes-platform`. Where a demo talks to an accounting system, the bundle marks the exchange **`simulated`**. A live 1C or SAP connector is project work for a named site (**P-ERP** / BL-169) |
| 8 | Low-code velocity | 8.0 | **REAL** | Dashboard builder, bundle deploy (`MarketplaceLocalBundleService.installLocalBundle`), spreadsheets |
| 9 | AI-assisted development | 9.0 | **REAL** | BL-178 **52/52 @100%**; BL-177/180 live smoke harness; soft re-soaks under [`docs/evidence/ai-generator/`](../evidence/ai-generator/). Residual for 10: optional multi-day plant journal — soft archives do **not** mint new scores |
| 10 | Security / RBAC | 8.5 | **PARTIAL** | Contract: [ADR-0066](decisions/0066-security-model.md). TOTP MFA GA (BL-153); ACL + trusted-channel (BL-154); SaaS tenant-admin + PG RLS (BL-155); secrets rotation (ADR-0065); SIEM audit (BL-156). Residual: hired pen-test (**G-01** / **P-PENTEST**), optional hard schema routing, WebAuthn (BL-194 / ADR-0056) |
| 11 | Deploy / scale / edge | 7.5 | **PARTIAL** | Cluster (hot standby 1+1 and multi-replica active-active) is Stable and confirmed on the lab stand; artifacts on [cluster](cluster.md). Helm + ARM edge, including Raspberry Pi 4 with 4 GB (BL-186/187). Federation of many peers and a CI load proof for 10+ peers are on the plan (BL-188) |
| 12 | Ecosystem / marketplace | 6.5 | **PARTIAL** | Marketplace GA + CI catalog gate (BL-183); partner directory `source=db` (BL-184); Partner Portal sync still external |
| 13 | Documentation / DX | 8.5 | **REAL** | Docs + ADRs; stub honesty in code; evidence folders under `docs/evidence/` |
| 14 | Stack modernity | 9.5 | **REAL** | Spring Boot 4, React 19, ClickHouse option in `gradle.properties` / `application.yml` |

### Protocol notes (detail stays on the technical page)

| Topic | Where an engineer reads it |
|-------|----------------------------|
| DNP3 write is latch and analog today (ADR-0057) | `Dnp3DeviceDriver.writePoint()` — matrix `PRODUCTION` + `POLL_WRITE`; CROB latch `g12v1` + analog float `g41v3` (optional `commandMode=sbo`). Pulse, trip-close, and the full control profile are on the plan — [drivers](drivers.md) |
| Partner directory | `PartnerProgramService` keeps the directory in the server (`source=db`). The external portal is set up separately, on request |
| Plant runs | Arranged on request via the field playbook. Lab journals live under [ot-trust](../evidence/ot-trust/) |

---

## AI-authoring lane (second scorecard)

> **Not a pin audit.** Weighted judgment. **Do not average** this lane with the classic 14-dim mean.  
> The 8.38 figure lived on `main` (PR #498). This revision moves two axes only, and only where this branch adds evidence. Classic OT mean stays **~8.0**.

**Goal:** AI authoring with formal guarantees · unified model · openness · air-gap.  
**Peer set:** PlantPulse (on-prem LLM / MCP), SymphonyAI IRIS Forge — not Ignition/PI as primary bar.  
**OT/MES/HMI** stay on the classic matrix; C1 FIELD is optional for this lane’s overall DoD.

| Axis | Weight | Today | Target | Maps from / evidence | Gap to 9.5 |
|------|:------:|:-----:|:------:|----------------------|------------|
| Unified model (tree / blueprints / CEL) | 0.20 | **8.5** | 9.5 | Classic #1 | Agent-queryable depth vs ontology peers |
| AI authoring (tree-first / MCP / Studio) | 0.25 | **9.0** | 9.5 | Classic #9; BL-178 52/52 | Multi-day plant journal. Logic-host acceptance is on the guarantees axis |
| Formal guarantees (ship / poka-yoke) | 0.25 | **8.3** | 9.5 | 0051, 0004, 0060; `--strict`, `deploy?strict=true`, catalog, agent ship REWORK, `hostKind` enum | Authoring `validate_bundle` / unqualified HTTP deploy stay WARNING by design |
| Openness (OSS / API / MCP / docs) | 0.15 | **8.7** | 9.5 | AGPL+dual; #13–14; MCP; ui-pack same-origin (0073); RSA require-signed on air-gap compose; Cosign GHCR keyless + CI smoke (**Lab Done**) | Partner Portal external; Cosign **customer-host** transcript still Gap; separate pack origin not claimed |
| Air-gap / sovereignty | 0.15 | **7.8** | 9.5 | On-prem + local-LLM playbook + RSA air-gap signed gate default + Cosign tooling Lab Done ([air-gap-signing](../evidence/air-gap-signing/README.md)) | **Partial.** Cosign field host Gap. No dated LLM soak ([air-gap-llm](../evidence/air-gap-llm/README.md)) |

**Weighted today:** \(0.20×8.5 + 0.25×9.0 + 0.25×8.3 + 0.15×8.7 + 0.15×7.8\) = **8.505** → **8.51**  
**Previous judgment:** **8.49** (air-gap 7.7 before RSA air-gap gate default).  
**Weighted target:** **9.50** (all axes at target)  
**Classic OT mean (unchanged):** **~8.0**

Air-gap +0.1 only for compose/apply default RSA require-signed + evidence stub. Cosign **tooling** Lab Done (no score bump until customer-host transcript). Dated LLM soak still open.

Related: [adr-tension-resolution](adr-tension-resolution.md), [0051](decisions/0051-poka-yoke-constraints-over-guards.md), [0004](decisions/0004-ai-artifact-generation-gates.md), [0060](decisions/0060-solution-authoring-constraints.md), [air-gap-deployment](air-gap-deployment.md).

---

## What is still being strengthened

Items that move the **code verified** scores toward 10/10. The numbers above stay until the next full audit. Domain notes: [roadmap.md § Domain gap audit](roadmap.md#domain-gap-audit--iot--scada--mes--erp-2026-07-09).

1. **OT drivers (7.0 → 9+):** matrix honesty is **closed (BL-191)**. A 7-day plant check is arranged on a named site (BL-140). DNP3 pulse / trip-close / full control, and the broader DA stacks, are on the plan. The lab catalog is not an OT 10/10 score.
2. **ERP L4 / MES (6.5 → 9+):** a live 1C or SAP connector is project work for a named site (**BL-169** / **P-ERP**). The lab marketplace path is in place; the score stays until that site and the live connector are in.
3. **AI (9.0 → 10):** harness bar Done. A multi-day plant journal is optional and arranged on request.
4. **Ecosystem (6.5 → 9+):** partner portal sync and the first external partner-hosted catalog are on the plan.
5. **Historian (9.5 → 10):** lab L gate met. What remains is a non-synthetic customer-scale run and the ops playbook for that site (jdbc + ClickHouse quality TCK are in place; ClickHouse is opt-in, not default CI; Scylla stays experimental).
6. **HMI (8.0 → 9+):** an on-site tablet soak is arranged with a named site (**P-HMI-FIELD**). An unmocked 60 FPS run at 500 elements is on the plan.
7. **Security (8.5 → 9+):** a dated third-party pen-test and retest letter are arranged on request (**G-01**). Hard schema table routing is optional. WebAuthn is planned (BL-194). Prep under [`security-pentest/`](../evidence/security-pentest/) is the engineering pack for that test. |
8. **Compliance:** the [compliance tender pack](compliance-tender-pack.md) is the annex (BL-192). FSTEC certification is arranged on the customer's request. This page does not quote a certificate number. IEC 62443 and GAMP certificates are not part of the product box.

---

## Program wave history (artifacts shipped)

Historical **program** scores tracked BL delivery velocity; they are **not** competitive readiness. Retained for release archaeology.

<details>
<summary>Wave 1–8 program columns (superseded by code verified)</summary>

| # | Dimension | W1 | W2 | W3 | W4 | W5 | W6 | W7 | W8 (program) |
|---|-----------|:--:|:--:|:--:|:--:|:--:|:--:|:--:|:------------:|
| 1 | Unified data model | 9.2 | 9.3 | 9.4 | 9.5 | 9.6 | 9.7 | 9.8 | 9.9 |
| 2 | SCADA / HMI | 7.8 | 7.9 | 8.0 | 8.5 | 8.6 | 9.0 | 9.3 | 9.6 |
| 3 | OT/IT connectivity | 6.8 | 6.9 | 7.0 | 8.5 | 8.7 | 9.3 | 9.5 | 9.7 |
| 4 | Historian | 7.5 | 7.6 | 7.7 | 8.5 | 8.6 | 9.0 | 9.3 | 9.6 |
| 5 | Automation / alarms | 8.0 | 8.1 | 8.2 | 8.6 | 8.7 | 9.1 | 9.4 | 9.6 |
| 6 | Workflow / BPMN | 7.0 | 7.1 | 7.2 | 8.5 | 8.6 | 9.0 | 9.3 | 9.6 |
| 7 | MES / ISA-95 | 6.2 | 6.4 | 6.6 | 8.5 | 8.8 | 9.5 | 9.6 | 9.7 |
| 8 | Low-code velocity | 8.5 | 8.6 | 8.7 | 8.8 | 9.0 | 9.5 | 9.6 | 9.7 |
| 9 | AI-assisted development | 9.4 | 9.6 | 9.7 | 9.8 | 9.85 | 9.95 | 9.97 | 9.98 |
| 10 | Security / RBAC | 7.2 | 7.3 | 7.4 | 8.0 | 8.8 | 9.3 | 9.5 | 9.7 |
| 11 | Deploy / scale / edge | 8.3 | 8.6 | 9.0 | 9.2 | 9.3 | 9.5 | 9.6 | 9.7 |
| 12 | Ecosystem / marketplace | 5.0 | 5.5 | 6.0 | 8.5 | 8.7 | 9.0 | 9.3 | 9.6 |
| 13 | Documentation / DX | 9.3 | 9.4 | 9.5 | 9.6 | 9.7 | 9.8 | 9.85 | 9.9 |
| 14 | Stack modernity | 9.0 | 9.0 | 9.0 | 9.0 | 9.0 | 9.0 | 9.0 | 9.5 |

Wave 8 program mean ~9.8 — **retracted** after code audit 2026-07-08.

</details>

---

## Update process

1. After each release tag, re-run **code audit**: drivers matrix, stub grep (`source.*stub`, `mode.*stub`), CI gates, integration tests, dated `docs/evidence/` lab archives.
2. Update **Code verified** column in this file **and** the RU twin; note delta in release notes / roadmap History.
3. Program wave columns (if used) track BL shipment only — never substitute for code verified.
4. Link evidence to tests, `packages/` paths, and evidence JSON/MD — not roadmap claims alone.
5. Lab PASS items in [parked-backlog](parked-backlog.md) become scorecard inputs only on a **named full audit** (this document).
6. After matrix edits, check the context pack with `python tools/ai-pack/build.py --check`. Do not commit the regenerated JSON; the Context pack workflow updates `competitiveGapIndex` on `main`.
7. **AI-authoring lane** weights/scores: update only with an explicit note (not folded into the classic 14-dim mean). A named pin audit may later replace the judgment column. 2026-10-13: guarantees 8.0→8.3 and air-gap 7.5→7.7 are **Partial** (see the lane section).
