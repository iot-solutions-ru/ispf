> **Language:** Canonical English. Russian edition: [ru/multi-tenant.md](../ru/multi-tenant.md).

# Multi-tenant SaaS (BL-125, BL-126, BL-155)

Logical separation of object trees by tenant in a single ISPF instance, with a **tenant-admin** local owner per customer branch.

Security-model contract (tenancy hard rules + honesty table): [0066-security-model](decisions/0066-security-model.md).

## Actors

| Actor | Role | `tenant_id` | Capabilities |
|-------|------|-------------|--------------|
| Platform ops | `admin` | **NULL** (required) | Create/delete tenants, global security, sees all. Only global admin bypasses `TenantScopeService`. |
| Tenant local admin | `tenant-admin` | required | Full owner of `root.tenant.{id}.*`: CRUD under branch, create users/roles for that tenant, assign roles within tenant, manage own quotas/usage. **Cannot** create tenants, see other tenants, reach the global `root.platform.*` subtree (its own `root.platform.*` is the virtual view of its branch), manage applications or the blueprint catalog, or grant global `admin`. |
| Tenant user | `operator` / `developer` / custom | required | Scoped to tenant branch + ACL |

**Critical rule:** `admin` role with non-null `tenant_id` is **forbidden**. Global admin always has `tenant_id` NULL. `tenant-admin` never bypasses tenant scope.

## Path structure

```text
root
├── root.platform                    ← shared / default (legacy demo; global admin)
└── root.tenant
    └── root.tenant.acme
        └── root.tenant.acme.platform   ← core catalog (same base folders as global platform)
            ├── .security / .users / .roles
            ├── .devices, .alert-rules, .operator-apps
            ├── .dashboards, .mimics, blueprints, .reports
            ├── .correlators, .workflows, .queries, .event-filters, .process-programs
            ├── .schedules, .data-sources, .bindings, .migrations
            └── .applications, .instances
            (MES / marketplace packs are not pre-seeded — tenant installs solutions itself)
```

**Principle:** object path is the stable namespace identifier; tenant is not tied to HTTP host.

**Canonical and virtual paths.** Storage, the database and the global admin use canonical paths: `root.tenant.{id}.platform.*`. A tenant account sees the same objects as `root.platform.*` (virtual root): request paths are expanded to its canonical branch and response paths are collapsed back. For a tenant account, `root.platform.*` therefore never means the global platform subtree, and a canonical path of its own branch resolves to the same object as the virtual one.

## Create tenant + local admin

```http
POST /api/v1/tenants
Authorization: Bearer <global-admin-token>
Content-Type: application/json

{
  "tenantId": "acme",
  "displayName": "Acme Corp",
  "enabled": true,
  "adminUsername": "acme-admin",
  "adminPassword": "change-me",
  "adminDisplayName": "Acme Admin"
}
```

Defaults when omitted: `adminUsername` = `{tenantId}-admin`, password auto-generated. Response includes **one-time** `adminUsername` and `adminPassword` (not a hash). Bootstrap creates the platform tree, `security/users/roles`, the local admin user (`roles: ["tenant-admin"]`, `tenant_id` set), and OWNER ACL on `root.tenant.{id}` (plus EDITOR for built-in operator/developer so the branch stays usable).

## API

| Method | Path | Who | Description |
|--------|------|-----|-------------|
| GET | `/api/v1/tenants` | global `admin` | List tenants |
| POST | `/api/v1/tenants` | global `admin` | Create tenant + bootstrap + local admin |
| GET | `/api/v1/tenants/{tenantId}` | global `admin` or that tenant's `tenant-admin` | Get tenant |
| DELETE | `/api/v1/tenants/{tenantId}` | global `admin` | Delete tenant and subtree |
| PUT | `/api/v1/tenants/{tenantId}/users/{username}` | global `admin` | Assign tenant to user |
| PUT | `/api/v1/tenants/{tenantId}/quotas` | global `admin` or own `tenant-admin` | Quotas: `maxDevices`, `maxObjects` |
| GET | `/api/v1/tenants/{tenantId}/usage` | global `admin` or own `tenant-admin` | Current usage |
| GET/POST/PUT/DELETE | `/api/v1/security/users/**` | `admin` or `tenant-admin` | Users (tenant-admin: same `tenant_id` only; cannot assign `admin`) |
| GET/POST/PUT/DELETE | `/api/v1/security/roles/**` | `admin` or `tenant-admin` | Roles (tenant-admin: built-ins read-only + own `tenant_id` custom roles) |

Login response includes `tenantId` when assigned. Cluster, license, federation, and audit remain **global-admin only**.

## Scope enforcement

User with `tenant_id` and **without** global `admin`:

- **Storage** remains `root.tenant.{id}.platform.*`
- **Sole-tenant / white-label API surface:** request and response paths use `root` / `root.platform.*` as if that were the only world (`TenantVirtualRoot`). Navigation stubs `root.tenant` / `root.tenant.{id}` are hidden.
- **Visibility:** only `root` and `root.tenant.{id}.platform.*` resolve. Another tenant's canonical paths, the global platform subtree, the stubs `root.tenant` / `root.tenant.{id}`, malformed paths and cross-tenant id lookups are refused (`403` on a path the caller supplied, `404` on a lookup by id); the response carries no data of the target. The rule sits in the object tree itself (`ObjectTreeTenantContext`, `ObjectTree`), so every API, the agent tools and the MCP server inherit it.
- **Write:** create/update/delete blocked outside the caller’s platform subtree (including other tenants’ canonical paths)
- **Role templates:** `root.platform.*` scope prefixes remap to `root.tenant.{id}.platform.*`
- **Users and roles:** a tenant admin manages only its tenant's users and roles; deleting a user or role through `DELETE /api/v1/objects/by-path` applies the same check.
- **Background work** (alert rules, bindings, correlators, event filters, schedules, workflows and their triggers, analytics, jobs, alarm shelving) runs in the scope of the tenant that owns the object, so a tenant rule cannot read or write another branch.
- History/events/WebSocket enforce the same expand-on-request / collapse-on-response rules. The WebSocket handshake resolves the tenant like an HTTP request, including the OIDC tenant claim (`ispf.tenant.oidc-tenant-claim`); subscriptions outside the caller's branch deliver nothing.
- **Accounts without a tenant:** once at least one tenant exists, an authenticated account that is neither global `admin` nor assigned to a tenant gets `403` ("Tenant assignment required") on every request except `/api/v1/auth/**`, `/api/v1/info` and `/actuator/**`; if the tenant directory cannot be read the answer is `503`. Before the first tenant is created, a single-tenant installation behaves as before.

Global `admin` sees and writes everything with **canonical** paths (no virtual rewrite). `tenant-admin` has OWNER-level object access within their branch only.

## Platform-scoped resources

Some resources are not tenant data and are managed only by platform accounts:

- **Applications** — `/api/v1/applications/**`, the agent's application tools, package import (`POST /api/v1/platform/packages/import`, agent `import_package` / `deploy_step_import`) and marketplace solution install answer `403` to tenant accounts; the check runs before any package snapshot is stored. Application SQL (migrations, seeds, SQL bindings, application reports, script-function SQL) runs as a per-application database login `ispf_app_<schema>` that owns only the application schema; `ispf.applications.sql-isolation.mode` is `auto` (default; falls back to the platform connection with a warning only while no tenant exists), `required` or `off`. Upgrade notes: [release-upgrade](release-upgrade.md#platform-upgrade-application-sql-logins-postgresql).
- **Blueprint catalog** — global and changed only by platform accounts (tenant create/update/delete is `403`). The `ownerTenantId` parameter restricts a blueprint to one tenant; other tenants cannot see, apply, instantiate or extend it, and its id or name answers `404`.
- **Installation operations** — tenants, federation, audit, cluster, backup, update, runtime settings, metrics and license stay global-admin only.

## Tenant-owned platform records

Some records live in shared platform tables rather than in the object tree. They carry the owning tenant:

- **Legacy schedules** (`/api/v1/schedules`) and **change sets** (`/api/v1/platform/change-sets`) store `tenant_id` (empty = platform). A tenant account lists, reads and applies only its own rows; the global admin sees all of them. A `scheduleId` already used by another owner answers `409`. A tenant schedule runs its action in the owning tenant's scope with the normal checks (not as trusted system code), and a tenant change set applies its operations in that tenant's scope. Rows created before the upgrade belong to the platform.
- **Operator-app documents and operator-agent sessions** are keyed by the tenant-qualified application id. A tenant account addresses its own operator apps by their local id; another tenant's app answers `404`.
- **Workflow instances** — claim, user-task completion, signals, messages and timers check that the instance's workflow is visible to the caller before the instance is loaded; an instance outside the caller's scope answers `404` like a missing one.

## Automated isolation matrix

`CrossTenantMatrixTest` (`packages/ispf-server`, runs with the backend tests) checks the rules above on every build. It reads the routes registered in Spring, the WebSocket endpoints, the `/ws/objects` message types and the MCP tools at test time, seeds tenants A and B with tenant-admin, developer and operator accounts and a set of B resources, and calls each surface as every A role with B's identifiers. A call fails the build when the response contains B data, B's state or an application deployed by the platform admin changes, a write aimed at B is accepted, a platform-only route does not answer `403`, an account without a tenant is not refused, or tenant B later reads what A wrote. A platform-admin control run checks that the probes reach B's resources at all.

A new route, endpoint or tool is probed without editing the test. When the matrix cannot aim it at tenant B, or when the expected answer is not "refused without B data", add an entry with a reason to `packages/ispf-server/src/test/resources/security/cross-tenant-allowlist.yml` (`platform-only`, `global`, `filtered`, `unseeded`, `skip`). An entry names one exact route key (`METHOD /path`), WebSocket endpoint, message type or MCP tool; wildcards are rejected, so a new route under a listed path is still probed. The build fails on a route that is neither covered nor listed, on an entry that names nothing, and on a targeted read that answers `2xx` on a route the platform-admin control reaches unless the route is listed as `filtered` or `global`. A mapping without an HTTP method is probed as `GET`, `POST`, `PUT`, `PATCH` and `DELETE`. On the WebSocket side only a handshake refused with `401` / `403` counts as a denial, and every endpoint must refuse the handshake of an account without a tenant. `CrossTenantIsolationRegressionTest` holds scenario tests for the tenant-owned records above, package import and alarm-shelf approval.

```bash
./gradlew :packages:ispf-server:test --tests 'com.ispf.server.tenant.matrix.*'
```

Per-probe results: `packages/ispf-server/build/reports/cross-tenant-matrix/report.md`.

## Local platform DB forbidden for tenants

Anyone with a non-null `tenant_id` (including **tenant-admin**) must **not** use the local/platform database. They may only use **external** JDBC data sources (remote DBs). Global `admin` is unchanged.

| Rule | Tenant callers |
|------|----------------|
| `connectionMode=internal` | Forbidden (create / update / test / execute) |
| External JDBC URL | Reject localhost, `127.0.0.0/8`, `::1`, link-local, private ranges (`10/8`, `172.16/12`, `192.168/16`, IPv6 ULA), and the host from `spring.datasource.url`. Driver allowlist unchanged. Private ranges can be re-allowed via `ispf.tenant.datasources.allow-private-addresses=true` (`ISPF_TENANT_DS_ALLOW_PRIVATE_ADDRESSES`) for OT/LAN deployments. |
| Script / BFF SQL with blank `dataSourcePath` | Forbidden (falls through to platform catalog) |
| Migrations / SQL bindings / reports | `dataSourcePath` must be an allowed external DS |
| Applications (`/api/v1/applications/**`, agent application tools, marketplace solution install) | Forbidden (`403`): applications are platform-scoped |
| Event journal purge | Limited to `root.tenant.{id}`; a blank path or an ancestor such as `root` means the whole tenant |
| Blueprints | Sees, instantiates and extends platform blueprints and those a platform account restricted to the tenant (`ownerTenantId`); cannot create, change or delete any (`403`) |

SQL of a registered application, deployed by a platform account, runs on PostgreSQL and H2 as a per-application database login that owns only the application schema (`ispf.applications.sql-isolation.mode`: `auto`, `required`, `off`). On PostgreSQL the platform database user needs `CREATEROLE`, and `pg_hba.conf` must accept the `ispf_app_*` logins; see [release-upgrade](release-upgrade.md#platform-upgrade-application-sql-logins-postgresql).

Tenant external data sources live under the sole-tenant path `root.platform.data-sources` (storage: `root.tenant.{id}.platform.data-sources`). Enforcement is centralized in `TenantLocalDataAccessGuard`. Object-tree persistence via `ApplicationSchemaSession.callWithPlatformCatalog` (without arbitrary SQL) remains allowed.

## Quotas (BL-126)

| Quota | Enforcement |
|-------|-------------|
| `maxObjects` | Objects under `root.tenant.{id}.platform.*` |
| `maxDevices` | Objects of type `DEVICE` in the same subtree |

Exceeded → `409 Conflict` on `POST /api/v1/objects`.

## Web Console

- **Global admin:** node **`root.tenant`** → **Tenants** panel — create tenant with optional local-admin password; assign users. Paths remain canonical.
- **Tenant users:** sole-tenant tree — explorer speaks `root` / `root.platform.*` only (server virtual root). Existing console helpers that hardcode `root.platform.*` work without a client remapper.

## Isolation mode (BL-155)

| Property | Default | Description |
|----------|---------|-------------|
| `ispf.tenant.isolation-mode` | `logical` | `logical` — path namespaces + API scope; `hard` — also provision/drop per-tenant PostgreSQL schema |
| `ispf.tenant.schema-prefix` | `tenant_` | Schema prefix when `hard` (`tenant_acme` for tenant `acme`) |
| `ispf.tenant.oidc-tenant-claim` | `tenant_id` | JWT claim mapped by `TenantScopeService` (OIDC). Empty claim name disables mapping; local user→tenant assignment still applies. |
| `ispf.tenant.db-row-isolation` | `true` | PostgreSQL RLS session GUCs (`app.tenant_id` / `app.tenant_bypass`) on shared object tables. No-op on H2. |

Env: `ISPF_TENANT_ISOLATION_MODE=logical|hard`, `ISPF_TENANT_SCHEMA_PREFIX=tenant_`, `ISPF_TENANT_OIDC_CLAIM=tenant_id`, `ISPF_TENANT_DB_ROW_ISOLATION=true|false`.

### DB row isolation (PostgreSQL RLS)

When `ispf.tenant.db-row-isolation=true` (default) on PostgreSQL:

- Migration `V86__tenant_row_level_security.sql` enables **FORCE ROW LEVEL SECURITY** on path-scoped tables (`object_nodes`, `object_variables`, `object_acl_entries`, `event_history`, `variable_samples`, `object_config_audit`, `object_edit_leases`, `alarm_shelves`, `alarm_shelf_requests`).
- Per request: global admin / unauthenticated → `app.tenant_bypass=on`; tenant user → `bypass=off` + `app.tenant_id=<id>`.
- Unset GUCs default-allow (Flyway / bootstrap / ObjectTreeLoad).
- H2 tests do **not** enforce RLS (Flyway skips V86 on H2).

### Honesty / status

| Layer | Status |
|-------|--------|
| Logical SaaS A≠B (path + API + role scope + tenant-admin) | **Done** |
| Sole-tenant / white-label virtual root (`root.platform.*` API surface) | **Done** (`TenantVirtualRoot`) |
| OIDC `tenant_id` claim mapping | **Done** |
| Hard mode schema provision/drop | **Done** (hooks) |
| DB row A≠B on shared platform object tables | **RLS Done** when `ispf.tenant.db-row-isolation=true` (PostgreSQL); physical schema split still optional |

### Comparison

| | Logical | Hard |
|---|---------|------|
| DB schema | Shared + RLS | Per-tenant schema provisioned; platform tables still shared + RLS |
| Path scope | `root.tenant.{id}.*` | Same + schema provision/drop |
| OIDC tenant claim | `tenant_id` (configurable) | Same |
| Local admin | `tenant-admin` bootstrap | Same |

See also [federation](federation.md), [roadmap](roadmap.md), [security](security.md).
