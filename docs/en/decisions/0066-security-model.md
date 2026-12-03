# ADR-0066: Platform security model (auth, RBAC, tenancy, ACL, secrets)

## Status

**Accepted** (2026-10-12) — consolidates the shipped security contract; does not change runtime behaviour.

**Amended** (2026-12-02) — tenancy layer and hard rules 7–10 reflect the core tree isolation (#982), the platform-scoped applications API, blueprint catalog and per-application SQL logins (#983), and the automated cross-tenant matrix with the tenant-owned schedules, change sets and operator-app records it covers.

**Amended** (2026-12-03) — added Hard Rule 11 covering function invocation authorization, admin-only `runAs` elevation, edit/deploy/blueprint guards, and author-scoped automation execution (removing implicit `systemTrusted` / nested bypasses).

## Context

Security behaviour is documented across [security](../security.md), [multi-tenant](../multi-tenant.md), federation on-behalf-of notes, and ADRs [0056](0056-webauthn-idp-mfa.md) / [0065](0065-secrets-key-rotation.md). Tenders and agents need **one decision record** that states what ISPF claims today, what is optional, and what remains Parked — without inventing a new stack.

Related field evidence: BL-153 (TOTP), BL-154 (per-variable ACL + trusted channel), BL-155 (tenant-admin + RLS), ADR-0065 (secrets-key rotation).

## Decision

### 1. Layered model (outer → inner)

| Layer | Contract | Primary code / docs |
|-------|----------|---------------------|
| **1. Authentication** | Caller identity via local Bearer session **or** OIDC JWT. Dev-only `X-ISPF-Role` is **off by default** (`ispf.security.local-role-header-enabled=false`). | `LocalBearerTokenFilter`, resource-server JWT, [security](../security.md) |
| **2. HTTP RBAC** | Built-in roles `admin`, `developer`, `operator`, `tenant-admin` (+ custom roles). Endpoint matrix in `IspfAuthorizationRules`. | [security § Access matrix](../security.md) |
| **3. Tenancy scope** | Canonical namespace `root.tenant.{id}.platform.*`, shown to tenant accounts as the virtual root `root.platform.*`; enforced in the object tree at resolution time, for HTTP, WebSocket, agent/MCP and background work alike; global `admin` always `tenant_id` NULL. | [multi-tenant](../multi-tenant.md), `TenantScopeService`, `ObjectTreeTenantContext`, `TenantTreeScopeFilter` |
| **4. Object ACL** | `object_acl_entries` (OWNER / EDITOR / …) on the tree. | Web Console Access tab, `ObjectAccessService` |
| **5. Member ACL** | Interactive paths run `VariableAclRequestContext.MEMBER`: variable `readRoles` / `writeRoles`, event/function `invokeRoles`. User-authored automation runs under its resolved author principal (never `systemTrusted`), and only admin-owned `runAs = true` functions elevate. | BL-154, `VariableMemberAccessService`, `AuthorPrincipalResolver` |
| **6. Federation ceiling** | HTTP peer: channel Bearer ∩ `X-ISPF-On-Behalf-Of-*` roles; channel is a **ceiling**, not an escalation path. Tunnel uses trusted-channel principal. | `FederationOnBehalfOfFilter`, [security § Per-variable ACL](../security.md) |
| **7. Secrets** | Ciphertext in vault / federation columns under AES-GCM envelope ([0065](0065-secrets-key-rotation.md)). Secrets are **not** object-tree variables. | `IspfSecretCipher`, `PlatformCredentialService` |

Denial order: unauthenticated → RBAC → tenant path visibility → object ACL → member variable ACL. Fail closed where documented (e.g. hub omits remote-only proxy variables without local ACL metadata).

### 2. Hard rules (must not regress)

1. **`admin` + non-null `tenant_id` is forbidden.** Global admin always bypasses tenant scope; `tenant-admin` never does.
2. **`tenant-admin` cannot** create tenants, see other tenants, grant global `admin`, or use the platform/local JDBC catalog (`TenantLocalDataAccessGuard`).
3. **Interactive user and agent data paths use MEMBER** for variable/history/export/analytics/WebSocket/Haystack/Brick/federated proxy-on-behalf-of. Schedulers and binding engines remain SYSTEM.
4. **Federation on-behalf-of roles = intersection** with the authenticated channel roles (no privilege escalation via headers).
5. **Secrets-key** may be YAML/env or DATABASE UI; rotation follows [0065](0065-secrets-key-rotation.md). Do not store master keys or plaintext credentials in the object tree.
6. **Production defaults:** `local-role-header-enabled=false`; prefer OIDC/`prod` profile; MFA optional until enabled (`ispf.security.mfa.*`).
7. **Tenant callers resolve only `root` and `root.tenant.{own}.platform.*`.** Other tenants' canonical paths, the global platform subtree, the `root.tenant` stubs, malformed paths and cross-tenant id lookups are refused with `403` / `404` and no data of the target. Background work on a tenant object runs in that tenant's scope. The WebSocket handshake resolves the tenant like HTTP, including the OIDC tenant claim.
8. **An account that is neither global `admin` nor assigned to a tenant gets `403` once any tenant exists** (except `/api/v1/auth/**`, `/api/v1/info`, `/actuator/**`); an unreadable tenant directory answers `503`. Tenant scope fails closed.
9. **Applications and the blueprint catalog are platform-scoped.** Tenant accounts get `403` on `/api/v1/applications/**`, the agent's application tools, package import, solution install and blueprint create/update/delete; the check runs before anything is stored. Records kept in shared platform tables (legacy schedules, change sets) carry their owning tenant, are visible and applied only within it, and run tenant work in the tenant's scope rather than as trusted system code. A blueprint restricted with `ownerTenantId` is invisible to other tenants. Application SQL runs as a per-application login `ispf_app_<schema>` that owns only its schema (`ispf.applications.sql-isolation.mode`).
10. **Every REST route, WebSocket endpoint and message type, and MCP tool is probed by the cross-tenant matrix or listed with a reason** in `security/cross-tenant-allowlist.yml` (`CrossTenantMatrixTest`); entries name exact keys (no wildcards), and a new surface that is neither covered nor listed fails the build. The "Done" claims below hold for the probed surfaces; every allowlist entry bounds them and states why the surface is not probed as tenant data.
11. **User-authored code cannot escalate privileges.** Function invocation enforces live caller/origin authorization at `FunctionService` with no implicit nested bypass (`isNested` does not authorize script-only targets). Controlled elevation exists solely through explicitly flagged `runAs = true` functions (`admin`-only to set/keep/deploy/rollback/blueprint-apply, re-verifying that the owner is enabled and still holds `admin`, and capped to `tenant-admin` within tenant scope); non-`runAs` nested calls drop back to the origin caller. Non-admins cannot create, modify, or delete `runAs` functions, functions they cannot invoke, tree functions that shadow a deployed `application_functions` entry, or admin-owned automations (`WORKFLOW`, `CORRELATOR`, `SCHEDULE`, `PROCESS_PROGRAM`, or admin-authored `@bindingRules`); save-time script validation checks statically resolvable `invoke_function` targets. Schedules, workflows (cron/event/webhook/retry), correlators, process programs, binding rules (`PUT`/`DELETE /binding-rules` restricted to configurator roles), and MQTT ingress bind `AuthorPrincipalResolver` (`unowned` with zero roles or live DB-checked author, never `systemTrusted`). See [function-invocation-authz](../../security/function-invocation-authz.md).

### 3. Tenancy honesty

| Mode / feature | Status |
|----------------|--------|
| Logical SaaS A≠B (path + API + `tenant-admin`) | **Done** (default `ispf.tenant.isolation-mode=logical`) |
| Sole-tenant virtual root | **Done** |
| Tree isolation at resolution boundary (HTTP, WebSocket, agent/MCP, background engines) | **Done** (#982) |
| Tenant-less non-admin refused once a tenant exists | **Done** |
| Applications API and blueprint catalog writes platform-only; `ownerTenantId` visibility | **Done** (#983) |
| Per-application SQL login confined to its schema | **Done** on PostgreSQL and H2 (`sql-isolation.mode=auto` falls back to the platform connection only while no tenant exists) |
| Automated cross-tenant matrix (REST, WebSocket, MCP) | **Done** in backend CI; the claims above hold for the probed surfaces, bounded by the allowlist entries (exact keys, each with a reason) |
| OIDC `tenant_id` claim (`ispf.tenant.oidc-tenant-claim`) | **Done** |
| PostgreSQL RLS (`ispf.tenant.db-row-isolation`, default true) | **Done** on PostgreSQL; **no-op on H2** |
| Hard mode schema provision/drop (`isolation-mode=hard`) | **Done** (hooks); platform tables still shared + RLS |
| Physical per-tenant table routing for all platform tables | **Optional / not claimed** |

### 4. MFA and identity follow-ups (explicit non-goals of this ADR)

- **TOTP GA** (BL-153) is the local MFA path — shipped.
- **WebAuthn / IdP OTP** remain [0056](0056-webauthn-idp-mfa.md) (**Parked**, BL-194) until a named tender unparks them.
- Hired pen-test (G-01) is evidence work, not a model change — see [pen-test-scope](../pen-test-scope.md).

### 5. Operator / agent profiles

Admin MCP / AI sessions use the full tool catalog under the caller's RBAC + MEMBER ACL. Operator copilot / `AgentProfile.OPERATOR` is further restricted by `OperatorAgentToolAllowlist` ([0006](0006-mcp-agent-tool-adapter.md)) — mutating platform tools stay out of operator mode.

## Consequences

- Runbooks stay authoritative for how-to; this ADR is the **product claim boundary** for tenders, scorecard Security row, and agent teaching.
- New security features must amend this ADR (or add a child ADR and link it here) when they change a hard rule or honesty cell.
- Docs: short pointers from [security](../security.md) and [multi-tenant](../multi-tenant.md).

### Risks

- Readers may treat the ADR as an implementation checklist — mitigated by linking runbooks and “Does not change runtime” status.
- Hard-mode wording can be oversold as full physical isolation — honesty table forbids that claim.

## Related

- [security](../security.md), [multi-tenant](../multi-tenant.md), [federation](../federation.md)
- [0056-webauthn-idp-mfa](0056-webauthn-idp-mfa.md), [0065-secrets-key-rotation](0065-secrets-key-rotation.md)
- [0006-mcp-agent-tool-adapter](0006-mcp-agent-tool-adapter.md)
- [compliance-tender-pack](../compliance-tender-pack.md) (G-03 / G-05)
