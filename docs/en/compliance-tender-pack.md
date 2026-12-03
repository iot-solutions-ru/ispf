> **Language:** Canonical English. Russian summary: [ru/compliance-tender-pack.md](../ru/compliance-tender-pack.md).

# Compliance tender pack (BL-192)

> **Status:** Stable — Documentation pack for enterprise tenders. Hub: [doc-status.md](doc-status.md).

Honest mapping of **what ISPF already ships** against common tender checklists (IEC 62443-oriented controls + GAMP-lite). This is **not** a product certification, validated CSV package, or pen-test report.

| | |
| --- | --- |
| **Backlog** | [BL-192](roadmap.md#bl-191193--domain-audit-follow-ups) — **Done** (docs pack published) |
| **Related** | [security](security.md), [multi-tenant](multi-tenant.md), [collaboration](collaboration.md) (config audit), [ai-development](ai-development.md) (AI audit), [certification](certification.md), [license-compliance](license-compliance.md), [air-gap-deployment](air-gap-deployment.md), [competitive-scorecard](competitive-scorecard.md) |
| **Do not claim** | IEC 62443 certified product · GAMP validated system · third-party pen-test pass · 21 CFR Part 11 certified |
| **On request** | FSTEC certification of the product is arranged when a customer asks. This pack does not quote a certificate number |

---

## How to use this pack in a tender

1. Attach this page (or export PDF) as the **compliance posture** annex.
2. Point evaluators at the linked runbooks for MFA, tenancy, audit export, and air-gap.
3. Copy open rows from the [gap register](#gap-register) into the RFP response as **planned / Partial** — do not rephrase gaps as Done.
4. Separate **platform security features** (this pack) from **site validation** (customer IQ/OQ/PQ, GAMP lifecycle) and from **license** obligations ([license-compliance](license-compliance.md)).

**Evidence classes** (same vocabulary as the scorecard):

| Class | Meaning |
| ----- | ------- |
| **Exists** | Runtime path + docs; usable in production with stated caveats |
| **Partial** | Foundation shipped; named gaps remain |
| **Gap** | Not shipped / stub / customer-owned only |
| **N/A (site)** | Belongs to integrator / owner validation, not the OSS platform binary |

---

## IEC 62443 mapping (lite)

Lite mapping to common **IEC 62443-3-3 / 4-2** style themes (FR / SR families). Not a clause-by-clause certificate matrix.

| Theme (62443-oriented) | ISPF posture | Evidence | Class |
| ---------------------- | ------------ | -------- | ----- |
| Identification & authentication (I&A) | Local bearer login; OIDC/Keycloak in `dev`/`prod`; TOTP MFA enrollment + optional `required-for-admin` + login `totpCode` | [security](security.md) — MFA, auth profiles | **Exists** (TOTP GA, BL-153 Done); WebAuthn / IdP OTP → **BL-194** |
| Use control / authorization | HTTP RBAC; per-object ACL; per-variable roles; role-template ISA-95 `scopePathPrefixes` on REST | [security](security.md) — access matrix, ACL, variables | **Exists** (RBAC + ACL + BL-157 templates) |
| System integrity | Signed bundles / license enforce flags; `StartupSecurityGuard` warnings; driver pack profiles | [deployment](deployment.md), [license-compliance](license-compliance.md), [plugins](plugins.md) | **Partial** |
| Data confidentiality | TLS at ingress (ops); JWT/OIDC; secrets via env/vault guidance — no built-in field-level encryption product | [security](security.md) production recommendations | **Partial** (ops-owned TLS) |
| Restricted data flow / zones | Logical tenant path namespaces; federation orthogonal to tenant; air-gap / DMZ runbooks | [multi-tenant](multi-tenant.md), [federation](federation.md), [air-gap-deployment](air-gap-deployment.md) | **Partial** — no formal zone/conduit product model |
| Timely response to events | Alert rules, correlators, work queue; security audit categories (`auth`, `mfa`, `acl`, `object`) | [automation](automation.md), `GET /api/v1/audit/events` | **Partial** |
| Resource availability | Hot standby 1+1 and multi-replica active-active are Stable and confirmed on the lab stand (artifacts on the cluster page); historian tiers and observability ship with their own runbooks | [cluster](cluster.md), [historian-tiers](historian-tiers.md), [observability](observability.md) | **Exists** for the cluster; wider federation scale is on the plan |
| Component authenticity / SBOM | Third-party notices + SBOM guidance for releases | [license-compliance](license-compliance.md), [third-party-notices](third-party-notices.md) | **Exists** (process); continuous attestation **Gap** |
| Multi-tenancy isolation | **Logical** SaaS A≠B (path+API+`tenant-admin`) **Exists**; OIDC `tenant_id` claim; **hard** mode schema provision/drop; **PostgreSQL RLS** on shared platform object tables when `ispf.tenant.db-row-isolation=true`; physical table routing still optional | [multi-tenant](multi-tenant.md) | **Exists** (logical + RLS on PG); hard table routing **Partial** |

### Zone / conduit note

ISPF does **not** ship a certified 62443 zone architecture. Typical tender response: map customer zones to **network segmentation + Keycloak + tenant namespaces + air-gap edge**, then cite this pack for software controls inside the application zone.

---

## GAMP-lite checklist

GAMP 5–style categories for computerized systems. ISPF is a **configurable industrial application platform** — category assignment for a site system is owned by the customer validation team.

| GAMP-lite topic | Platform contribution | Site / integrator | Class |
| --------------- | --------------------- | ----------------- | ----- |
| Intended use / URS | Product docs: [product](product.md), [architecture](architecture.md), [roadmap](roadmap.md) | Customer URS | **Exists** (docs) / **N/A (site)** |
| Risk assessment | Competitive + domain gap honesty; OT maturity labels | Customer FMEA / risk file | **Partial** / **N/A (site)** |
| Supplier assessment | Open source + dual license; partner curriculum stub | Vendor audit questionnaire | **Partial** — [certification](certification.md), [partner-program](partner-program.md) |
| Spec / design | ADRs under `docs/en/decisions/`, object model, API | Design qualification | **Exists** (engineering docs) |
| Configuration mgmt | Object tree revisions, If-Match; config audit trail | Change control SOP | **Exists** — [collaboration](collaboration.md) |
| Build / release | Gradle CI, release dogfood, demostand pins | IQ of deployed build | **Partial** — [release-dogfood](release-dogfood.md), [testing](testing.md) |
| Access control | RBAC + MFA + ACL (see above) | SOPs, joiner/leaver | **Exists** / **Partial** |
| Audit trail | Security audit events + CSV export + SIEM webhook; object config audit; AI tool audit | Retention / review SOP | **Exists** (BL-156 Done); WORM/retention still ops |
| Backup / restore | Deploy / demostand / air-gap runbooks | DR test evidence | **Partial** / **N/A (site)** |
| IQ / OQ / PQ | Lab training + certification path stubs | Formal protocols | **Gap** (platform) / **N/A (site)** |
| Deviation / CAPA | Alarm/work-queue workflows only | QMS outside ISPF | **Gap** (as QMS) |
| Electronic records / signatures | Auth + audit events; **not** Part 11 / Annex 11 certified e-sign | Legal assessment | **Gap** — do not claim |

---

## AI agent and customer data

Checked against the code on `main` (2026-12-02). When you copy a statement into a tender response, copy its limits too.

| Statement | What it rests on | Class |
| --------- | ---------------- | ----- |
| **ISPF does not train or fine-tune AI models on customer data.** | The platform has no training or fine-tuning code. It sends inference requests only (`/chat/completions`, Ollama `/api/chat`, `/embeddings` for context-pack search) to the endpoint the customer configured. What happens to those requests on the model side is governed by the model provider's terms, or by the customer when the model is self-hosted. | **Exists** |
| **The customer connects the AI model; ISPF ships no built-in external model.** | No model weights ship with ISPF. Defaults: `ispf.ai.provider=noop`, empty `base-url`, empty `model`. No AI call is made until an administrator sets them (`ISPF_AI_*` or System → Settings). Supported providers: `openai-compatible` (vLLM, llama.cpp server, LocalAI, or an external provider the customer chooses), `ollama`, `custom-url`. No fallback to a public endpoint: BPMN `LLM_COMPLETE` with an empty base URL fails. YandexGPT and GigaChat have no built-in adapter. | **Exists** |
| **Data stays inside the customer's perimeter; no telemetry to the vendor.** | No usage telemetry, crash reporting or analytics SDK in the server or the Web Console. OTLP metrics and tracing are off by default and go only to the customer's collector. The default install makes the outbound connections listed below. None of them carries object, telemetry, prompt or user data. With a self-hosted model, the update check off, and the catalog off or pointed at an internal mirror, the server itself connects only to hosts the customer configured. | **Exists**, with the default connections below |
| **AI agent actions are recorded in the audit journal.** | Agent and MCP tool calls are recorded in the AI tool audit journal `ai_tool_audit`. Some AI paths are not recorded yet, and that journal is separate from the security journal `audit_events`. See the coverage list below and **G-09**. | **Partial** |

If the customer points the agent at an external provider, prompts and the object data the agent reads go to that provider. That is the customer's choice and falls under the provider's terms.

### Outbound connections in a default install

| Connection | When | What is sent | How to turn it off |
| ---------- | ---- | ------------ | ------------------ |
| Update check `GET https://api.github.com/repos/iot-solutions-ru/ispf/releases/latest` | Hourly, server side (`ispf.platform.update.check-enabled=true`) | Anonymous request with `User-Agent: ispf-server`; no version, no installation id. GitHub sees the server's public IP. | `ISPF_UPDATE_CHECK_ENABLED=false` |
| Solution catalog `https://marketplace.ispf.ai` | Server side, only when a user opens the catalog or installs from it (`ispf.marketplace.enabled=true`) | Catalog queries; on install or download, a random installation id and the listing slug; for paid listings, the activation code | `ISPF_MARKETPLACE_ENABLED=false`, or `ISPF_MARKETPLACE_DEFAULT_URL` pointed at an internal mirror |
| Map tiles `https://{a,b,c}.tile.openstreetmap.org` | From the user's browser, when a dashboard map widget uses the default tile URL | Ordinary tile requests, which show the map area being viewed | Set the widget `tileUrl` to an internal tile server |

Everything else that leaves the server goes where the customer points it: the AI base URL, federation peers, SIEM webhook, notification channels, application outbox, OTLP collector, Git remotes, device drivers.

### AI agent audit coverage today

Recorded in `ai_tool_audit`. Each row holds the signed-in user who ran the agent or MCP client, tool name, status, errors, provider, model, token counts, turn and step number, and time. Arguments are stored as a SHA-256 hash, not as text.

- AI Studio agent, Admin Copilot and the operator agent profile: every completed model round (`agent_llm_round`), every tool call, including calls refused by a guard (`agent_tool_<name>`), parse errors, turn finish, and plan approval with the approving user (`agent_plan_approved`).
- MCP clients over HTTP (`/api/v1/ai/mcp`) and stdio: every tool call, including MCP meta tools (`mcp_<tool>`).
- `POST /api/v1/ai/tools/validate-bundle` (`validate_bundle`), `POST /api/v1/ai/tools/dry-run-deploy` (`dry_run_deploy`), `GET /api/v1/ai/models` (`list_models`), `POST /api/v1/ai/bundles/generate` (`generate_bundle`).

Read access: `GET /api/v1/ai/agent/sessions/{id}/audit` (admin, JSON or CSV) while the session exists; totals in `GET /api/v1/ai/agent/metrics`.

Not covered yet (tracked as **G-09**):

1. `POST /api/v1/ai/solutions/generate`, including `apply=true`, which deploys a tree, dashboards and an alert, writes no `ai_tool_audit` row.
2. BPMN AI tasks `LLM_COMPLETE` and `INVOKE_AGENT` write no `ai_tool_audit` row.
3. `ai_tool_audit` is not part of `audit_events`. It is not in `GET /api/v1/audit/events`, its CSV export, the SIEM webhook or the hash chain. Agent actions write nothing to `audit_events`: for example, an object deleted by the agent produces no `object.deleted` event; only a delete through the REST API does.
4. Object changes made by the agent are recorded in `object_config_audit` with actor `system`, not the user's name, and are not marked as agent changes.
5. Bundle deploy, rollback and import, and edits of the object tree, functions, dashboards and alerts, are not written to `audit_events` for any actor, agent or human. Pull request [#986](https://github.com/iot-solutions-ru/ispf/pull/986) (open, not merged) adds `bundle.*` events with the actor kind for bundle deploy, import, rollback and delete. It does not add events for edits of the object tree, functions, dashboards and alerts.
6. The full arguments and results of tool calls are kept only in the agent session. A session is deleted after `ispf.ai.agent-session-ttl-hours` (default 24) without activity. After that the REST export for the session returns 404. The `ai_tool_audit` rows stay in the database and can only be read with SQL.
7. When an `ai_tool_audit` write fails, the server logs a warning and the action still runs.
8. Not recorded: a model call that fails or is cancelled, a repeated call refused by the loop guard when it stops the turn, a `list_reports` call that ends in a clarifying question, and the model call made by the agent's answer check (LLM judge).

Tender wording that is true today: *"AI agent and MCP tool calls are recorded in the AI tool audit journal with the user, tool, result, model and time."* Do not write "all AI agent actions are recorded in the audit journal" until G-09 is closed.

---

## Gap register

Open items that tenders often treat as blockers. Track engineering work under Phase 27 BL rows — this register is the tender-facing view.

| ID | Topic | Today | Gap | Owner BL / doc |
| -- | ----- | ----- | --- | -------------- |
| G-01 | **Independent pen-test** | Hardening guidance + unit/API tests + **SOW prep** [pen-test-scope.md](pen-test-scope.md) + [pen-test-roe.md](pen-test-roe.md) + [pen-test-questionnaire.md](pen-test-questionnaire.md) + operator [pen-test-prep.md](pen-test-prep.md) + [pen-test-cases.md](pen-test-cases.md) + **vendor pack** [pen-test-vendor-pack.md](pen-test-vendor-pack.md) + lab preflight/inventory under `docs/evidence/security-pentest/` | No published third-party pen-test report; Phase 27 metric “pentest pass” **not met** | Hired assessment using vendor pack + scope/RoE/cases; archive redacted report + retest under `docs/evidence/security-pentest/` |
| G-02 | **Audit trail GA** | Append audit + CSV export + SIEM webhook (`ISPF_AUDIT_SIEM_WEBHOOK_URL`) | Retention/WORM not productized; not a full GxP audit package | [BL-156](roadmap.md#phase-27--enterprise-security) **Done**; [collaboration](collaboration.md); [ai-development](ai-development.md) |
| G-03 | **Hard multi-tenancy** | Logical SaaS A≠B + `tenant-admin` **Done**; hard mode schema provision/drop + OIDC claim; **PostgreSQL RLS** on shared platform object tables **Done** when `ispf.tenant.db-row-isolation=true` | Physical per-tenant **table routing** still optional; H2 does not enforce RLS — **do not claim** physical schema isolation or H2 row isolation | [BL-155](roadmap.md#phase-27--enterprise-security); [multi-tenant](multi-tenant.md) |
| G-04 | **MFA completeness** | Persisted TOTP + `required-for-admin` + login UX **Exists** (BL-153 Done) | WebAuthn / Keycloak OTP → BL-194; default MFA off | [BL-153](roadmap.md#phase-27--enterprise-security); [security](security.md); ADR [0056](decisions/0056-webauthn-idp-mfa.md) |
| G-05 | **Per-variable / custom roles** | Variable roles + history ACL + event/function `invokeRoles` API/UI + ISA-95 template scopes on REST; interactive analytics, agent, WebSocket/editor, Object Query/function/binding evaluation, expression, and federation HTTP/tunnel on-behalf-of paths enforce `MEMBER` ACL | **Closed / Exists for interactive paths.** OQ omits denied live/historian columns and expanded rows; HTTP and agent function invocation carries MEMBER context into nested queries. HTTP federation peers limit delegated roles to channel ∩ on-behalf-of roles, preventing service-account privilege escalation. Health probes remain channel-only with no variable values/history, and scheduler/binding-engine `SYSTEM` automation still does not apply end-user ACL | [BL-154](roadmap.md#phase-27--enterprise-security) **Done**, [BL-157](roadmap.md#phase-27--enterprise-security) **Done** |
| G-06 | **IEC 62443 certification** | This lite mapping | No accredited 62443 product certificate in the box. A sponsored 62443 program is separate future work. FSTEC certification is a different request and is arranged when the customer asks — it is not this row | Out of scope for the BL-192 docs pack; FSTEC on request |
| G-07 | **GAMP / CSV package** | This checklist + engineering docs | No supplier IQ/OQ templates or validated-state claim | Customer validation; [certification](certification.md) training only |
| G-08 | **Security doc drift** | Scorecard / code: TOTP REAL; [security](security.md) MFA + per-var ACL + tenancy/RLS pointers aligned (2026-08-30) | Prefer this pack + tests for tender evidence; re-check after WebAuthn (BL-194) | Docs maintenance |
| G-09 | **AI agent audit coverage** | Agent and MCP tool calls in `ai_tool_audit` (user, tool, status, model, time; arguments as hash) | Solution generator and BPMN AI tasks not recorded; `ai_tool_audit` not in `audit_events` / SIEM / hash chain; agent object changes recorded as actor `system`; full arguments kept only for the session lifetime — see [AI agent audit coverage today](#ai-agent-audit-coverage-today) | [ai-development](ai-development.md); bundle deploy audit with actor kind: [PR #986](https://github.com/iot-solutions-ru/ispf/pull/986) (open) |

---

## Evidence quick links

| Need | Where |
| ---- | ----- |
| RBAC / MFA / ACL | [security](security.md) |
| Tenant isolation modes | [multi-tenant](multi-tenant.md) |
| Object change history | [collaboration](collaboration.md) — `object_config_audit` |
| Security audit API | `GET /api/v1/audit/events`, `GET /api/v1/audit/events/export` |
| AI tool audit | [ai-development](ai-development.md) — `GET .../sessions/{id}/audit`; coverage and gaps: [AI agent and customer data](#ai-agent-and-customer-data) |
| Offline / DMZ install | [air-gap-deployment](air-gap-deployment.md) |
| License / SBOM obligations | [license-compliance](license-compliance.md) |
| Training (not compliance cert) | [certification](certification.md) |
| Score honesty | [competitive-scorecard](competitive-scorecard.md) — Security **8.5 PARTIAL** (audit 2026-09-09; **G-01** pen-test still open) |
| Pen-test SOW prep (G-01) | [pen-test-vendor-pack.md](pen-test-vendor-pack.md) · [pen-test-scope.md](pen-test-scope.md) · [pen-test-roe.md](pen-test-roe.md) · [pen-test-questionnaire.md](pen-test-questionnaire.md) · [pen-test-prep.md](pen-test-prep.md) · [pen-test-cases.md](pen-test-cases.md) |
| WebAuthn / IdP MFA plan (G-04 / BL-194) | ADR [0056](decisions/0056-webauthn-idp-mfa.md) |
| Roadmap / DoD | [roadmap](roadmap.md#definition-of-done--1010-overall) item 10 |

---

## Acceptance (BL-192)

| Criterion | Status |
| --------- | ------ |
| IEC 62443 mapping lite published | **Met** — this page |
| GAMP-lite checklist published | **Met** — this page |
| Gap register (pen-test, audit trail, hard tenancy, …) | **Met** — this page |
| Linked from DoD item 10 + competitive scorecard | **Met** |
| Product certified / pen-test passed | **Not claimed** |
