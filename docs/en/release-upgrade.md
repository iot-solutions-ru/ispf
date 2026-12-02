> **Language:** Canonical English. Russian edition: [ru/release-upgrade.md](../ru/release-upgrade.md).

# Release / bundle upgrade compatibility

> **Status:** Lab gate (ADR-0064 Wave 2). Hub: [doc-status.md](doc-status.md).

What ISPF proves today about upgrading solutions and platforms — and what it does **not**.

Policy source: [0064-release-compatibility-lts](decisions/0064-release-compatibility-lts.md). Bundle wire field: `manifest.formatVersion` (omit ⇒ `1`). Semver product field: `manifest.version` — see [applications](applications.md) § Semver and format contract.

## Proven in CI / unit tests (lab)

| Gate | Proof | Honesty |
|------|-------|---------|
| Accept current format | `BundleFormatVersionTest` — omit or `formatVersion: 1` validates | Lab only |
| Reject unsupported format | Same test — `formatVersion: 99` → ERROR | Lab only |
| Catalog pilot validates + redeploys | `BundleUpgradeCompatGateTest` — `examples/marketplace-catalog/marketplace-demo` validates at format `1`, local marketplace install succeeds twice (redeploy same `appId`) | Lab H2 / MockMvc — **not** a production rolling upgrade |
| Semver major bump warn | Existing validate path on major `version` bumps | Docs in applications.md |

Evidence note: [release-compat/2026-10-12-bundle-upgrade-lab-gate.md](../evidence/release-compat/2026-10-12-bundle-upgrade-lab-gate.md).

## Not proven yet (explicit residual)

| Gap | Why |
|-----|-----|
| **Cluster image N → N+1** rolling upgrade | Gate defined in [0070-cluster-rolling-upgrade](decisions/0070-cluster-rolling-upgrade.md); dual-image CI soak still open |
| Live customer plant upgrade journals | Field evidence, not CI |
| Bundle `formatVersion: 2` dual-read | No format bump yet; tighten `additionalProperties` only with a bump |

Do **not** claim scorecard Deploy/scale 10/10 or “zero-downtime upgrade” from this lab gate.

## Operator checklist (lab / demostand)

1. Confirm platform build documents supported `formatVersion` range (`BundleFormatVersions.MIN_SUPPORTED`…`MAX_SUPPORTED`).
2. Validate bundle (`ispf pack` / `POST …/bundle/validate`) before deploy.
3. Redeploy same `appId` to exercise reconcile (safe for marketplace-demo).
4. For major **product** semver bumps, read validate warnings and migration notes.

## Platform upgrade: application SQL logins (PostgreSQL)

From this release, SQL of a registered application runs as a database login that owns only the application schema (`ispf.applications.sql-isolation.mode`, default `auto`). Check the following before upgrading a PostgreSQL installation.

| Item | What to do |
|------|------------|
| `CREATEROLE` | The platform database user creates one login per application schema: `ALTER ROLE ispf CREATEROLE;` (run as a superuser). Without it, application SQL is refused with HTTP 503 once a tenant exists or in `required` mode; a platform without tenants falls back to the platform connection and logs a warning. |
| Login names | `ispf_app_<schema>` (lower case; long names are shortened with a hash suffix). The login is `NOINHERIT`, has no other attributes, and is granted to the platform user. Its password is derived from the platform secret, so every node computes the same value and nothing is stored. |
| `pg_hba.conf` | The logins connect to the platform database from the ISPF hosts with password authentication (`scram-sha-256`). A rule that lists users must also match them: on PostgreSQL 16+ `host ispf /^ispf_app_ 10.0.0.0/8 scram-sha-256`; on older versions use `all` in the user column for the ISPF database and hosts, or an `@file` list. `+ispf` does not match: the platform user is a member of the logins, not the other way round. |
| PostgreSQL 14 and older | Schema `public` grants `CREATE` to everyone, so a login could create objects there. ISPF revokes it on schemas the platform user owns. When `public` belongs to `postgres`, preparing a login fails and names the fix; run as the owner or a superuser: `GRANT CREATE ON SCHEMA public TO ispf; REVOKE CREATE ON SCHEMA public FROM PUBLIC;` (or `ALTER SCHEMA public OWNER TO ispf;`). PostgreSQL 15+ needs nothing. |
| Automatic `REVOKE` | On PostgreSQL 14 and older, ISPF itself runs `REVOKE CREATE ON SCHEMA <schema> FROM PUBLIC` on every schema the platform user owns (typically `public` when the platform user created the database), the first time a login is prepared. This changes the privileges of that schema for all other database users and applications that rely on creating objects there; grant `CREATE` to those roles explicitly beforehand. Schemas owned by other roles are never changed automatically. |
| Other refusals | Preparing a login also fails when the platform `search_path` contains an application schema, or when a `SECURITY DEFINER` function outside extensions is executable by the login (revoke `EXECUTE` from `PUBLIC` on such functions). |
| Existing application schemas | On first use the schema and its objects are transferred to the login, and default privileges in the schema are reset. Nothing else changes in the data. |
| Connection count | Each node keeps a pool of up to `ispf.applications.sql-isolation.max-pool-size` (default 4) connections per application login in use, on top of the platform pool. Size `max_connections` accordingly. |
| PgBouncer | Pools are per user: every login gets pools of its own. With `auth_file`, add the logins (or switch to `auth_query` with an `auth_user`); with `auth_query`, nothing to add. Session pooling works; with transaction pooling note that ISPF sets the schema with `SET search_path` on every borrowed connection, inside the transaction that runs the work. |
| Commit order | A migration step commits on the application login first and records the ledger row on the platform connection second. If the second commit fails, the step has run but is not recorded and runs again on the next deploy: keep migration SQL re-runnable (`IF NOT EXISTS`). |
| Uninstall | Removing an application closes its pool. The login and the schema are kept (the login owns the schema); drop both by hand when the data is no longer needed. |
| `application_outbox` view | Read-only (`SELECT` only) for the login. The application can drop it in its own schema, which affects only that application; ISPF recreates it when the node prepares the login again after a restart. |
| Opt out | `ispf.applications.sql-isolation.mode=off` keeps the previous behaviour for single-tenant installations. |

Helm: `ispf.applications.sqlIsolationMode` in [`values.yaml`](../../deploy/helm/ispf/values.yaml); the chart does not create the PostgreSQL user, so grant `CREATEROLE` and adjust `pg_hba.conf` on the database you point it at.

## Platform upgrade: AI model defaults

From this release no AI setting points at a public service by default. Installs that already set provider, base URL and model are not affected.

| Item | What to do |
|------|------------|
| `ispf.ai.model` default | Was `gpt-4o-mini`, now empty. If provider and base URL are set but the model is not, set `ISPF_AI_MODEL` (or `ai.model` in System → Settings) to the model id your model server serves. BPMN AI tasks (`LLM_COMPLETE`, `INVOKE_AGENT`) now fail with `LLM model is not configured` when no model is set (neither `ispf.ai.model`, nor `model` in the `modelRef` credential metadata, nor a model id as `modelRef`). The AI Studio agent has no such check: with an empty model its request goes out with `"model": ""` and the model server rejects it. |
| BPMN AI tasks | `LLM_COMPLETE` and prompt-only `INVOKE_AGENT` used `https://api.openai.com/v1` when `ispf.ai.base-url` was empty. They now fail with `LLM base URL is not configured` (and, when the model is empty too, `LLM model is not configured`). Set `ISPF_AI_BASE_URL`, or put `baseUrl` in the metadata of the credential named by `modelRef`. With provider `noop` the tasks return the same `AI disabled (noop)` stub as before. |
| `.env.example` | No AI provider is enabled and every AI line is commented. An existing `.env` keeps its own values. |
| Unchanged | `ispf.ai.provider` default `noop`, `ispf.ai.base-url` default empty, `api-key-env` default `OPENAI_API_KEY` (read when `ispf.ai.api-key` is empty). |

## Related

- [0064-release-compatibility-lts](decisions/0064-release-compatibility-lts.md)
- [0070-cluster-rolling-upgrade](decisions/0070-cluster-rolling-upgrade.md)
- [0069-cluster-consistency](decisions/0069-cluster-consistency.md)
- [applications](applications.md) — deploy / format contract
- [deployment](deployment.md) — install / Helm
- [marketplace](marketplace.md) — catalog pilots
