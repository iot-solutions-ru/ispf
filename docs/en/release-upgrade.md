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

## Platform upgrade: application execution budgets

From this release, ISPF measures how long application code runs and how many rows it reads (`ispf.applications.execution-budgets.mode`, default `warn`). In `warn` mode nothing is stopped: an exceeded budget only writes a log line and increments a metric. Upgrading changes no behaviour.

| Budget | Property (default) | Measured on |
|--------|--------------------|-------------|
| Statement time | `sql-statement-timeout` (`60s`) | Each SQL statement an application runs at run time: script-function SQL steps, SQL bindings, application reports, queries on the application's internal data source. |
| Rows | `sql-max-rows` (`100000`) | Rows one of those queries returns. |
| Function time | `function-timeout` (`120s`) | One top-level script function (application or object script), nested calls included. |
| Concurrency | `max-concurrent-per-app` (`32`) | Top-level script functions of one application (or one object, for object scripts) running at once on a node. |

Migrations, seeds and test fixtures are never measured or limited. ISPF sets no `statement_timeout` on the database, its roles or the `ispf_app_*` logins. Set a budget to `0` to disable it.

**Measure before you enforce.**

1. Run the upgraded platform in `warn` mode through a normal production cycle, including shift ends, reports and month-end jobs.
2. Look for log lines from `ExecutionBudgetRecorder`: `Application execution budget <budget> exceeded by <application> (<source>): observed …, limit …; allowed to continue`. Each application and budget logs at most once per `log-interval` (`60s`); the line counts the reports it skipped. A line ending in `still running` names a call that is past its budget and has not returned yet; calls in flight are checked every `sweep-interval-ms` (`5000`).
3. Watch the counter `ispf.applications.execution.budget.exceeded` (Prometheus: `ispf_applications_execution_budget_exceeded_total`), tagged `budget` (`sql-statement-time`, `sql-rows`, `function-time`, `concurrency`), `action` (`warned`, `enforced`) and `source` (`function`, `sql`).
4. For each report, fix the application (an index, a `LIMIT`, paging, a smaller batch) or raise that budget above the largest value you observed.
5. Set `mode=enforce` once the warn logs stay quiet.

In `enforce` mode:

- An application statement gets a JDBC query timeout and is cancelled when it runs too long. Inside a function, the timeout is the shorter of the statement budget and the time left to the function. A shorter `@Transactional(timeout)` of the platform transaction still applies.
- A query that returns more than `sql-max-rows` rows fails. Rows are not silently dropped.
- Reports are the exception: they read at most their own `maxRows` (lowered to `sql-max-rows` when it is larger) and return the first rows with `truncated: true`, as before.
- A function is stopped before its next script step once its time is spent; work done in its transaction is rolled back. When the function runs inside the caller's transaction, that transaction is rolled back too.
- A function that has already finished when its time runs out keeps its result. The overrun is only logged and counted (`action=warned`).
- A call over the concurrency cap is refused immediately.

The API answers HTTP 503 for time budgets, 422 for the row budget and 429 for the concurrency cap, with `budget`, `limit` and `observed` in the problem body. `off` turns measurement off as well.

Limits of the current implementation:

- A script function is stopped only between steps or by the timeout of its SQL. A single non-SQL step (an advisory-lock wait, a call to the platform) runs to its end.
- External JDBC data sources, Java functions (`ispf.function.java.enabled`) and CEL expressions are not covered.
- Workflow-engine loops are covered only through the script functions they call. Object scripts share one concurrency cap per object path.
- Code that unwraps a budgeted connection to a driver class (for example `org.postgresql.PGConnection`), or reaches the connection through `DatabaseMetaData`, works on the driver object without budgets. Run-time application SQL does neither.
- Exceedances go to the server log and the metric only, not to the event journal.

Helm: `ispf.applications.executionBudgetsMode` and `ispf.applications.executionBudgets.*` (including `logInterval`) in [`values.yaml`](../../deploy/helm/ispf/values.yaml).

## Platform upgrade: tenant-owned records and isolation checks

Migration `V103` adds a nullable `tenant_id` to `platform_schedules` and `platform_change_sets`. Existing rows keep `NULL`, which means platform-owned. On installations without tenants only the last four rows of the table (workflow, alarm-shelf, operator-app UI and federation tunnel) change behaviour.

| Item | Change | What to do |
|------|--------|------------|
| Legacy schedules (`/api/v1/schedules`) | Tenant-owned. A tenant account lists and upserts only its own schedules; the global admin sees all. A `scheduleId` already used by another owner answers `409`. A tenant schedule runs its action in the tenant's scope with normal checks instead of as trusted system code. Rows created before the upgrade are platform-only. | Before or right after the upgrade, review `platform_schedules` on installations with tenants: rows a tenant created earlier become platform rows and keep running in the global scope as before, but the tenant no longer sees them. Disable rows that should not act globally (`UPDATE platform_schedules SET enabled = FALSE WHERE schedule_id = ...`, or upsert with `enabled: false` as the global admin), then let the tenant recreate them with its own account (a new `scheduleId` if the old row stays). Prefer tree schedules for new work. |
| Change sets (`/api/v1/platform/change-sets`) | Tenant-owned; list, read, apply and force-apply only within the owner (the global admin sees all). A tenant change set computes conflicts and applies its operations in the tenant's scope, whoever applies it. Older change sets are platform-only. | Re-create pending tenant change sets after the upgrade if a tenant account must apply them. |
| Package import and bundle deploy | `POST /api/v1/platform/packages/import` and the agent tools `import_package` / `deploy_step_import` answer `403` to tenant accounts, before any snapshot is stored. | Import packages with a platform account. |
| Operator-app documents and operator agent | Keyed by the tenant-qualified application id; a tenant account no longer falls back to bundles, manifests or reports outside its scope. Documents a tenant stored before the upgrade under the unqualified id are not shown. | Re-upload such documents, or move the rows to the tenant-qualified id (`<tenantId>__<appId>`). |
| Workflow instance control | Claim, user-task completion, signal, message and timer delivery answer `404` for an instance that is missing or outside the caller's scope (a missing instance used to answer `400`). | Clients that branch on `400` for an unknown instance handle `404`. |
| Alarm-shelf approval | `POST /api/v1/alarm-shelves/approvals/{id}/approve` and `/reject` require `admin`, as documented. | Grant `admin` to approvers. |
| `GET /api/v1/operator-apps/{appId}/ui` | An unknown or invisible app answers `404` instead of `500`. | — |
| `/ws/federation/tunnel` | A handshake without peer credentials answers `401` (`400` for a registration without a site name) instead of `200` without upgrade. | — |

## Platform upgrade: automation owners (V104)

Schedules, workflows, correlators, process programs, binding rules and MQTT ingress dispatch now run with the live roles of their owner instead of as trusted system code. With RBAC enabled, an artifact without an owner, or owned by an account that is not in the ISPF user store, runs with no roles and every access-checked action it attempts is denied. The upgrade assigns owners to existing artifacts so they keep working:

| Item | Owner after the upgrade | When |
|------|-------------------------|------|
| Legacy schedules (`platform_schedules`) | `ispf:system` | Migration `V104` |
| Deployed application functions (`application_functions`) | The app's latest human deployer (`deployed_by` from `V102`); empty when none is recorded. Every existing row keeps `run_as = FALSE`. | Migration `V104` |
| Tree schedules, workflows, correlators, process programs; binding rules | The node's last editor when that is an enabled local account, otherwise `ispf:system` | Once, on the first start with `ispf.security.rbac-enabled=true`, before schedulers tick |

`ispf:system` is a reserved owner that only the server assigns. It runs as `admin`, capped to `tenant-admin` inside the artifact's tenant, which is what these artifacts could do before the upgrade. The one-time backfill logs a WARN with the number of objects and rules per owner (`V104 owner backfill assigned owners ...`). It does not depend on demo fixtures (`ispf.bootstrap.fixtures-enabled`, off by default): it runs on every install with RBAC enabled. In a cluster one replica at a time claims it through a lease that is renewed while the pass runs. It completes only once: an artifact that loses its owner later is not backfilled again. If it fails on any object, it logs an ERROR (`V104 owner backfill failed on N objects`), stays pending, and runs again on the next start; objects it already did are not changed.

After the upgrade:

1. Review what was assigned to `ispf:system`. To narrow an artifact to a person's rights, have that person re-save it (the owner becomes the account that saves it). An admin-owned artifact can only be changed by an admin; an `ispf:system` artifact inside a tenant can also be changed by that tenant's `tenant-admin`.
2. Watch for WARN lines `Automation at <path> has no owner` and `... is owned by '<name>', who is not in the user store`. Such an artifact does nothing that needs a permission until an appropriate account re-saves it.
3. Before deleting a user account, re-save the automations that user owns under another account: once the account is gone they run with no roles. A disabled owner is refused outright.
4. Accounts that exist only in an external identity provider (OIDC/Keycloak) and not in the ISPF user store count as unknown owners. Re-save their automations under a local account.
5. Operators who edited binding rules through `PUT` / `DELETE /api/v1/objects/by-path/binding-rules` now get `403`; the endpoints require `developer`, `tenant-admin` or `admin`. The Web Console already shows the rule editor only to these roles.
6. With RBAC disabled nothing is enforced and the backfill waits until the first start with RBAC enabled.
7. Objects created or edited while RBAC was disabled: a signed-in user's save still records that user as owner, while saves without sign-in and platform code record no owner. The backfill covers everything still owner-less on the first start with RBAC enabled. If RBAC is disabled again after that start, objects created in the meantime stay owner-less and run with no roles once RBAC is back on: re-save them under the intended account.
8. Binding rules that come from a user blueprint run as the account that last saved that blueprint (recorded by the server on each save) whenever the server rewrites them without a user, for example at startup. Blueprints saved before the upgrade have no recorded account; their rules keep the owner the backfill gave them until someone saves the blueprint.
9. In a cluster, replicas that start while the claiming replica is still running the backfill do not wait for it: for that short window (the backfill runs before schedulers tick on the claiming replica) owner-less automations on the other replicas can still run with no roles and log `has no owner` WARN lines. They recover on their own once the backfill commits; if the claiming replica fails, the marker stays and the next start retries.

<a id="container-uid-10001"></a>

## Platform upgrade: the container does not run as root (uid 10001)

`docker-compose.vps-single.yml` and `docker-compose.vps-cluster.yml` start the JVM as uid/gid `10001` (the same user as the all-in-one image). The host directory mounted at `/opt/ispf/data` must be owned by that user. That includes `ui-packs` and `drivers`. A tree unpacked as root is not writable by the container.

**Symptom.** The container restarts. The log shows `AccessDeniedException` or `Permission denied` on `/opt/ispf/data`.

**Fix.**

```bash
sudo chown -R 10001:10001 /opt/ispf/data
docker exec ispf-vps-replica-1 id
```

`id` inside the container prints `uid=10001`. `deploy/vps-single-rollout.sh` runs that `chown` before it installs a jar or removes containers, and again after it unpacks driver packs (that unpack runs as root). The check is the whole tree, not only the top directory: any file whose uid is not `10001` (for example `ui-packs` or `drivers`) triggers `chown -R`. `ISPF_SKIP_CHOWN=1` only skips the `chown`. It does not allow the script to stop the running server while any file is still owned by another uid. After driver packs are unpacked, the same owner check and write probe run again, before systemd is stopped and before containers are removed. `deploy/tools/check-data-dir.sh` checks that uid `10001` can create a file, using the image the compose file already runs (`eclipse-temurin:25-jre-jammy`). If that check fails, the script stops and the running server is left in place. `ISPF_SKIP_DATA_DIR_CHECK=1` skips the write probe. There is no `vps-cluster-rollout.sh` in this repository; on a cluster host run the `chown` by hand. See [VPS demostand](vps-demostand.md).

## Related

- [0064-release-compatibility-lts](decisions/0064-release-compatibility-lts.md)
- [0070-cluster-rolling-upgrade](decisions/0070-cluster-rolling-upgrade.md)
- [0069-cluster-consistency](decisions/0069-cluster-consistency.md)
- [applications](applications.md) — deploy / format contract
- [deployment](deployment.md) — install / Helm
- [marketplace](marketplace.md) — catalog pilots
