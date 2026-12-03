# Changelog

All notable changes to the **ISPF platform** are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project follows [Semantic Versioning](https://semver.org/spec/v2.0.0.html)
for the platform version in `gradle.properties` (first stable tag: 1.0.0).

**Scope:** platform core, server, web-console, drivers, AI agent — not per-application
bundle changelogs (those live in each package manifest).

**Related history:** [roadmap](docs/en/roadmap.md) (phase journals),
[ADRs](docs/en/decisions/readme.md), [GitHub Releases](https://github.com/iot-solutions-ru/ispf/releases)
(tagged releases may lag `gradle.properties` version bumps).

Russian summary: [docs/ru/changelog.md](docs/ru/changelog.md).

**Pull requests** add a fragment under [changelog.d/](changelog.d/) and [docs/ru/changelog.d/](docs/ru/changelog.d/). Do not add bullets here; `python tools/changelog/assemble.py --version <version>` does that under the release heading.

## [Unreleased]

### Breaking changes

- **Binding rules need a configurator role to change.** `PUT /api/v1/objects/by-path/binding-rules` and `DELETE /api/v1/objects/by-path/binding-rules/{ruleId}` require `ROLES_CONFIG` (`developer`, `tenant-admin`, `admin`) instead of `ROLES_READ`; `operator` now gets HTTP 403. Reading rules is unchanged. The Web Console already shows the rule editor only to these roles; scripts and integrations that change rules with an `operator` token must use a configurator account.
- **User-authored automation runs with its owner's live roles.** Schedules (legacy and tree), workflows, correlators, process programs, binding rules and MQTT ingress dispatch no longer run as trusted system code. With RBAC enabled, an artifact without an owner, or owned by an account that is not in the ISPF user store (deleted, or known only to an external identity provider), runs with no roles: every access-checked action is denied and a WARN names the artifact. There is no fallback to `operator`. A disabled owner is refused. Existing artifacts are given owners on upgrade (see Upgrade notes); deleting an account stops the automations it owns.
- **`owner` / `author` in payloads are ignored.** The server records the authenticated caller (or keeps the existing owner) for tree functions, bundle and package function descriptors, blueprint functions, schedules and binding rules. The reserved owner `ispf:system` can only be assigned by the server, and a principal named `admin` or `system` that is not a stored admin account is never treated as an admin owner.
- **Nested calls inside a `runAs` function use one principal for the check and the execution.** An ordinary function called from a `runAs` function is both authorized and executed as the original caller; script-only helpers (`executeQuery`) are authorized and executed as the elevated owner. A deployed `runAs` function without a recorded owner is refused instead of taking the owner of the tree descriptor. Details: [function-invocation-authz](docs/security/function-invocation-authz.md#32-functioninvocationscope--unified-enforcement-in-functionservice).

### Upgrade notes

- **Automation owners (`V104`).** Migration `V104` sets the owner of every legacy schedule (`platform_schedules`) to `ispf:system` and the owner of every deployed application function to the app's latest human deployer (`deployed_by` from `V102`, empty if none); no existing function gains `runAs`. On the first start with RBAC enabled, before schedulers tick, the server gives each owner-less tree schedule, workflow, correlator, process program and binding rule its node's last editor when that is an enabled local account, otherwise `ispf:system`, and logs a WARN summary. This completes once: if any object fails, the server logs an ERROR and retries the whole pass on the next start. Each save of a user blueprint records the saving account (`blueprint_definitions.rules_author`), and binding rules the server re-materializes from that blueprint without a caller (startup sync) run as that account, so admin- and system-authored blueprint rules keep working after a restart. `ispf:system` runs as `admin`, capped to `tenant-admin` inside the artifact's tenant, so these artifacts keep the rights they had. After the upgrade, review the artifacts owned by `ispf:system` and have the intended author re-save the ones that should run with fewer rights, and re-save automations owned by accounts you plan to delete or that exist only in OIDC/Keycloak. Steps: [release-upgrade](docs/en/release-upgrade.md#platform-upgrade-automation-owners-v104).

### Added

- **Tender pack: AI agent and customer data** — [compliance-tender-pack](docs/en/compliance-tender-pack.md#ai-agent-and-customer-data) states what the code does today on model training, who connects the model, outbound connections in a default install (update check, solution catalog, map tiles) and AI agent audit coverage; the open audit gaps are listed as G-09. Russian section in [docs/ru/compliance-tender-pack.md](docs/ru/compliance-tender-pack.md).
- **Cross-tenant isolation matrix** — `CrossTenantMatrixTest` probes every REST route, WebSocket endpoint and MCP tool as tenant A against tenant B; a new surface must be covered or listed with a reason in `security/cross-tenant-allowlist.yml`. Docs: [multi-tenant](docs/en/multi-tenant.md#automated-isolation-matrix), [ADR-0066](docs/en/decisions/0066-security-model.md).
- **Generated OpenAPI 3 contract (`/v3/api-docs`)** — wired `springdoc-openapi-starter-webmvc-api:3.2.1` via standalone configuration and `OpenApiEndpointPolicy` / `OpenApiConfiguration` customizers (without annotating controllers). Exposes curated `platform` (`/v3/api-docs`, `/v3/api-docs.yaml`, `/v3/api-docs/platform`) and admin-only `admin` (`/v3/api-docs/admin`, `/v3/api-docs.yaml/admin`) OpenAPI 3.1 specs with deterministic sorting, pruned component schemas, and path exclusions covering internal/system/admin/AI-studio/WebSocket routes when `includeAdminEndpoints=false`. Respects auth by default (`ispf.openapi.access-level=CONFIG`, configurable `PUBLIC`/`CONFIG`/`ADMIN`; automatic escalation to `ADMIN` if `includeAdminEndpoints=true`; ui-pack scoped tokens denied with HTTP 403; Swagger UI disabled). `info.license` is `AGPL-3.0-only OR LicenseRef-ISPF-Commercial` (dual licensing, `LICENSE-COMMERCIAL.md` referenced); no `servers` are published unless `ispf.openapi.server-url` / `ISPF_OPENAPI_SERVER_URL` is set, so clients resolve the base URL from the request.
- **Code-derived AI ContextPack & divergence gate (`tools/ai-pack/build.py`)** — derived `scriptSteps` (27, cross-checked across `FunctionScriptValidator` and `FunctionScriptEngine`), `widgetTypes` (43, adding `scada-mimic` across `BundleManifestValidator`, `apps/web-console/src/types/dashboard.ts`, and the pack), `bundleManifest`/`bundleSchema` (24 fields matching `schema/bundle.schema.json` and `ApplicationBundleDeployService.BundleManifest`), and `driverCatalog` + `driverReadinessSummary` (163 drivers matching `DriverCatalogMetadata` / `DriverProductionMatrix`, `DriverCapabilityRegistry`, `DriverEvidenceRegistry`, and `gradle/driver-packs.json`). Added `--check`, `--output`, and `--no-embed` flags, `ContextPackContractParityTest` verifying fresh output against live registries (without relying on committed static pack files), and standalone CI job `contract-parity` (required by `pr-fast-ok`). Driver catalog docs and the pack now carry an evidence-based **assurance** label next to the registry maturity: `22 PRODUCTION` (real third-party interop peer, named field verification, or no external peer by design), `91 LAB-TESTED` (registry PRODUCTION backed only by an in-process lab codec + loopback test), `50 BETA`, `0 STUB`; the former “PRODUCTION (lab codec and loopback test)” wording is gone.
- **AI output rights notice** — [ai-output-rights](docs/en/ai-output-rights.md) / [ru](docs/ru/ai-output-rights.md): informational notice that agent output produced in the customer's installation belongs to the customer, with no warranty of originality and with model provider terms possibly applying. It is separate from the license; `LICENSE`, `LICENSE-COMMERCIAL.md` and `NOTICE` are unchanged.
- **modbus-tcp SCADA write/poll** — typed HOLDING writes encode FLOAT/INT/DOUBLE with byte order via `encodeValue`; `holdingWriteFc` chooses FC06 or FC16 (default 16). Dense maps can batch FC01–FC04 reads with `pollMaxGap` (default `0` for install compatibility). Optional non-positive `*FrameOffset` aligns PDU starts with Modbus Poll-style frames. Partial poll success keeps the device RUNNING when at least one point reads; write verify + short holdoff reduce poll overwrite of a lagging PLC image.
- **Bundle change audit** — deploy, package import, rollback, bundle-object create/update/delete and application uninstall write one `audit_events` row each (category `bundle`) on success and on failure, from every entry point (REST, Git pull, marketplace, AI generator, MCP and agent tools). Details record the actor, `actorKind` (`human_ui`, `api_token`, `ai_agent`, `system`, `unknown`), auth method, tenant scope, bundle version and previous version, a manifest diff summary, and an optional `X-ISPF-Change-Reason`. Migration V102 adds nullable `deployed_by` / `actor_kind` to `application_bundle_deployments`; `GET /api/v1/applications/{appId}/deploy/history` and the console history lists show them for new deploys. The Web Console now sends `X-ISPF-Client: web-console` (a label, not an authorization input). Rollback still does not revert SQL migrations — see [applications](docs/en/applications.md#change-audit-and-deployment-authors).
- **Execution budgets for application code** — `ispf.applications.execution-budgets.mode`: `off`, `warn` (default), `enforce`. Run-time application SQL (script-function SQL steps, SQL bindings, application reports, internal data source queries) is timed per statement (`sql-statement-timeout`, default `60s`) and its rows are counted (`sql-max-rows`, default `100000`); script functions are timed as a whole (`function-timeout`, default `120s`) and limited per application and node (`max-concurrent-per-app`, default `32`). `warn` only logs (at most once per application, budget and `log-interval`) and increments `ispf.applications.execution.budget.exceeded`; nothing is interrupted. `enforce` sets a JDBC query timeout and row cap on application statements, stops an overdue function before its next step and refuses calls over the concurrency cap (HTTP 503 / 422 / 429); reports truncate to their `maxRows` instead of failing, and a function that already finished keeps its result. Migrations, seeds and test fixtures are never budgeted, and no `statement_timeout` is set on the database or the `ispf_app_*` logins. Helm: `ispf.applications.executionBudgetsMode`. Measure in `warn` before enabling `enforce`: [release-upgrade](docs/en/release-upgrade.md#platform-upgrade-application-execution-budgets).

### Changed

- **Tenant-owned schedules and change sets; platform-only package import.** Legacy schedules and change sets record their owning tenant (migration `V103`; existing rows stay platform-owned). Package import is refused for tenant accounts. Operator-app documents use tenant-qualified ids, and workflow instance control answers `404` outside the caller's scope. Upgrade notes: [release-upgrade](docs/en/release-upgrade.md#platform-upgrade-tenant-owned-records-and-isolation-checks).
- **BREAKING: tenant tree isolation fails closed, global automations lose sight of `root.tenant.*`.**
  - Global alert rules, correlators, workflows, schedules and binding rules (objects under `root.platform.*`) now run in the global platform scope and can no longer read or reference objects under `root.tenant.*`. Such references resolve as not found. Before upgrading, find global automations that point into a tenant partition, then move each one into that tenant's own `root.tenant.<id>.platform.*` tree (or recreate it from that tenant's account).
  - Once at least one tenant exists, an authenticated user who is neither a global `admin` nor assigned to a tenant gets HTTP 403 on every API call except `/api/v1/auth/*`, `/api/v1/info` and `/actuator/*` (the WebSocket handshake is also refused). This includes the built-in global `operator` and `developer` accounts and any other global non-admin user: they lose API access as soon as the first tenant is created. Assign such users to a tenant or give them the `admin` role. With no tenants registered (single-tenant install) nothing changes. Whether global non-admin roles should keep a read-only or global-only view instead is an open product decision; this release keeps the fail-closed behaviour. If the tenant table cannot be read, such requests get HTTP 503 instead of 403.
  - The blueprint catalog is global: tenant users get HTTP 403 from `POST /api/v1/blueprints`, `PUT` / `DELETE /api/v1/blueprints/{id}` and `POST /api/v1/blueprints/from-object`, and a tenant solution install reports an error for each blueprint it carries instead of writing it into the shared catalog. Nothing is changed when the request is refused. `GET /api/v1/blueprints/attachments` and `upgrade-instances` only cover objects the caller can see.
  - `GET` / `PUT /api/v1/credentials/by-path` resolve the path in the caller's tenant partition (a tenant's `root.platform.credentials.x` is its own `root.tenant.<id>.platform.credentials.x`), refuse paths outside the caller's scope with HTTP 403 and require read / write access on the path.
  - A workflow `webhookSlug` is global (the webhook URL has no tenant), so it must now be unique across tenants: activating a workflow whose slug is already taken is rejected with HTTP 400 `webhookSlug is already in use`, and an already ambiguous slug (several ACTIVE workflows) disables the webhook instead of letting the last one win. Rename one of the duplicates and activate it again. The same check applies when `webhookSlug` or `status` of a workflow is changed through the generic variables API (`PUT /api/v1/objects/by-path/variables`), and the check and the activation are atomic. Uniqueness also holds across cluster replicas: an activation takes a short database lease on the slug (`platform_leader_locks`), so another replica that has not yet received the activation cannot claim the same slug; if the lease table or the workflow tree cannot be read, the activation is refused with HTTP 503 (deactivations still go through). The lease is released when the activation fails or when the replica that holds it deactivates the workflow or changes its slug; a slug given up on a different replica can be claimed elsewhere about two minutes later. A workflow already ACTIVE with that slug (re-activation, reapplied bundle, retried request on another replica) takes no lease and is not blocked.
  - `GET /api/v1/workflows/instances/{id}/steps`, `POST /api/v1/workflows/instances/{id}/cancel` and `POST /api/v1/workflows/dead-letters/{id}/resolve` answer with a generic not-found for another tenant's instance or dead letter (no workflow path in the body, and nothing is cancelled or marked resolved).
  - The `webhookSlug` uniqueness check covers every writer of a workflow's `webhookSlug` or `status`, not only the REST APIs: agent tools, platform refs (`write()`), script runtime writes, binding rules and solution bundles. A binding rule that would copy a slug owned by another ACTIVE workflow is not applied and is recorded as a failed evaluation.
  - Referencing a missing or invisible object from a correlator, alarm shelf or binding rule now answers HTTP 404 (it was 400 for correlators), the same code alert rules already used. The service-level exception is still an `IllegalArgumentException` with the message `Unknown object: <path>`.

- **AI model defaults no longer point at a US service** — `ispf.ai.model` (`ISPF_AI_MODEL`, runtime setting `ai.model`) now defaults to empty instead of `gpt-4o-mini`. `ispf.ai.provider` stays `noop` and `ispf.ai.base-url` stays empty, so a fresh install calls no model. `.env.example` no longer enables `openai-compatible` with `https://api.openai.com/v1`: all AI lines are commented, with examples for Ollama, a self-hosted OpenAI-compatible server (vLLM, llama.cpp server, LocalAI) and an external provider of your choice. BPMN `LLM_COMPLETE` and prompt-only `INVOKE_AGENT` no longer fall back to `https://api.openai.com/v1` when no base URL is set; the task fails with `LLM base URL is not configured`, and with `LLM model is not configured` when the model is empty too (a `baseUrl` / `model` in the `modelRef` credential metadata still works). Installs that relied on the old model default or on the fallback must set `ISPF_AI_MODEL` / `ISPF_AI_BASE_URL`: [release-upgrade](docs/en/release-upgrade.md#platform-upgrade-ai-model-defaults).
- **modbus-tcp write field preference** — `writePoint` prefers `value` over `raw` when both are present (previously `raw` first). Numeric strings still accepted. `INT16`/`UINT16` encode with `Math.rint` (e.g. `250.7` → `251`) instead of truncating toward zero.
- **modbus-tcp RAW multi-register write** — `RAW` mappings with `count > 1` are rejected on write (single-register RAW only).
- **Applications are platform-scoped** — tenant accounts get HTTP 403 on `/api/v1/applications/**` and the agent's application tools, including the application test tools; installing a marketplace solution from a tenant account is refused the same way. Applications, their schemas and their SQL are managed by platform accounts.
- **Application SQL runs on a per-application database login** (PostgreSQL, H2) — migrations, seeds, SQL bindings, application reports, script-function SQL steps, test fixtures and internal data sources of a registered application run as a login that owns only the application schema. Statements that use platform tables or another schema are refused by the database (HTTP 403). The platform database user needs `CREATEROLE` on PostgreSQL. `ispf.applications.sql-isolation.mode`: `auto` (default; falls back to the platform connection with a warning only while no tenant exists), `required`, `off`. A read-only `application_outbox` view (`SELECT` only) in each application schema lists that application's outbox rows; the `plant-discrete-mes` example uses it. Platform reads of application tables, such as the MES shift lookup for event frames, run as the same login. H2 statements that need administrator rights are refused with HTTP 403. SQL on a schema that belongs to no application is never run on the platform connection for a tenant account. On PostgreSQL 14 and older, `CREATE` on schemas owned by the platform user is revoked from `PUBLIC`; preparing a login is refused when another schema still allows it, when the platform `search_path` contains an application schema, or when the login could call a `SECURITY DEFINER` function. Removing an application closes its connection pool. Upgrade notes (`CREATEROLE`, `pg_hba.conf`, PgBouncer, commit order): [release-upgrade](docs/en/release-upgrade.md#platform-upgrade-application-sql-logins-postgresql).

### Fixed

- **Authorization boundary for functions, `runAs` elevation, and user-authored automation** — closed privilege escalation paths across function calls, edits, bundles, blueprints, schedules, binding rules, MQTT ingress, workflows, correlators, and process programs ([ADR-0066 Rule 11](docs/en/decisions/0066-security-model.md), [security](docs/en/security.md), migration `V104`):
  - **Runtime invocation and `runAs`:** `FunctionService` enforces caller/origin ACLs and script-only policy without the implicit `isNested` bypass. Added admin-only `owner` and `runAs` fields to `FunctionDescriptor` and `application_functions` (`V104`); `runAs = true` elevates only when the recorded `owner` is still enabled and holds `admin` (capped to `tenant-admin` in tenant scope), and nested `runAs = false` calls drop elevation back to the origin caller. Direct script/ref execution (`PlatformScriptBridge`, `PlatformRefExecutor`, `PulseVariableFunctionHandler`, `FederationTunnelLocalProxyService`) enforces write/invoke/cancel ACLs against the active principal.
  - **Save, deploy, delete, and blueprint guards:** Non-admins (`developer`, etc.) receive HTTP 403 when trying to set or keep `runAs`, edit/delete `runAs` functions or functions they cannot invoke, shadow deployed `application_functions` in the tree, write/delete admin-owned automations (`WORKFLOW`, `CORRELATOR`, `SCHEDULE`, `PROCESS_PROGRAM`, or admin-authored `@bindingRules`), mutate `owner` or weaken protected variable `readRoles`/`writeRoles`, or deploy/rollback/package-import/blueprint-apply bundles/blueprints introducing `runAs` or non-invokable targets. Static validation (`FunctionScriptValidator`) checks resolvable `invoke_function` targets at save time.
  - **Author-scoped automation:** Removed `systemTrusted` from `PlatformSchedulerService` and `WorkflowTaskExecutor`; tightened `PUT`/`DELETE /api/v1/objects/by-path/binding-rules` from `ROLES_READ` to `ROLES_CONFIG` (`IspfAuthorizationRules`); added `author` tracking (`BindingRule`) and `owner` tracking (`V104` `platform_schedules`, tree schedules, workflows, correlators, process programs) so background ticks, MQTT ingress, reactive bindings, correlator actions, process programs, and triggered workflows run strictly with their author's live permissions (no roles under RBAC when the owner is missing or not in the user store, never `systemTrusted`). Running a workflow no longer claims a blank owner.
  - **Owner integrity:** `runAs` elevation requires a stored, enabled admin account or the server-only owner `ispf:system`; owner names are not trusted on their own. Owners are server-stamped on bundle deploy, package import, blueprint save and schedule upsert. The function call-depth limit (8) is now checked by one rule on every invocation path (one path used to stop a level earlier).
- **Dependabot npm pins** — web-console overrides lift `minimatch` ^10/^11 to **11.0.10** (alerts #155 / #157), `terser` to **5.51.4** (alert #159) and `ws` to **8.23.1** (GHSA-37g9-w4hg-h9qr, unbounded pong DoS on 8.0.0–8.22.2). Commons Lang alert #112 dismissed: runtime is already forced to `3.21.0` (≥ 3.18.0).
- **Correlator numeric cast** — an integral value outside the `long` range is clamped to `Long.MIN_VALUE` / `Long.MAX_VALUE` before the narrowing cast (CodeQL `java/tainted-numeric-cast`). Callers still reject values outside their own bounds.
- **Expression evaluation: stack overflow returns an error** — `ExpressionEvaluationService` (`POST /api/v1/expressions/evaluate`, process program expressions) now returns `Expression is too complex to evaluate (stack overflow)` and logs a warning when any step overflows the stack, instead of letting the error escape the request thread. The `call` / `fire` / `queryRows` / `queryScalar` patterns are unchanged and are now pinned by tests.
- **Correlator cooldown variable writes** — `PUT /api/v1/objects/by-path/variables` for `cooldownSeconds` and `sequenceGapSeconds` on a `CORRELATOR` now applies the same rule as correlator create/update. A negative value, a value above `Integer.MAX_VALUE`, or a non-integral number is rejected with HTTP 400 and the stored value stays unchanged; `0` stays allowed. An integral fraction such as `-3.0` is treated as that integer. The check runs in the REST controller only. A non-integral `windowSeconds` (for example `30.5`) is now rejected with HTTP 400 `windowSeconds must be an integer`, and an integral fraction such as `-1.0` or the text `0.0` follows the integer rules.
- **Correlator occurrence threshold variable writes** — `PUT /api/v1/objects/by-path/variables` for `minOccurrences` on a `CORRELATOR` now applies the same rule as correlator create/update. A value below 1, a value above `Integer.MAX_VALUE`, or a non-integral number is rejected with HTTP 400 and the stored value stays unchanged; `1` stays allowed. An integral fraction such as `0.0` is treated as that integer. The check runs in the REST controller only.
- **Correlator SMS and email target variable writes** — `PUT /api/v1/objects/by-path/variables` for `actionType` and `actionTarget` on a `CORRELATOR` now checks a `SEND_SMS` or `SEND_EMAIL` target the same way as correlator create/update. An unreadable target is rejected with HTTP 400 and the stored value stays unchanged. The check runs in the REST controller only. When notification checks are not wired, the format check is skipped and the write is not rejected.
- **Correlator SMS and email empty target writes** — `PUT /api/v1/objects/by-path/variables` for `actionTarget` on a `CORRELATOR` whose action is `SEND_SMS` or `SEND_EMAIL` now rejects an empty, blank or `null` target with HTTP 400 and `actionTarget is required`, the same check and message as correlator create/update, and keeps the stored value. Switching `actionType` to `SEND_SMS` or `SEND_EMAIL` while the stored target is blank is rejected the same way. This check runs before the target format check and does not depend on notification checks being wired. A `null` `actionTarget` is rejected the same way for every action type, not only `SEND_SMS` and `SEND_EMAIL`, and a non-string value (for example a number) is checked as the text that would be stored. Replaces the earlier behaviour where a blank target was stored.
- **Correlator source event variable writes** — `PUT /api/v1/objects/by-path/variables` for `eventName`, `secondEventName` and `targetObjectPath` on a `CORRELATOR` now applies the same declared-event check as correlator create/update. An unknown event is rejected with HTTP 400 and the stored value stays unchanged. A value with surrounding whitespace is rejected, so it is not stored with spaces. Writing `targetObjectPath` checks the event names already stored. A blank target path skips the lookup. A target object that does not exist is reported as HTTP 404, as on create and update. In general, an `UnknownObjectReferenceException` raised while a variable is written through `PUT /api/v1/objects/by-path/variables` now maps to HTTP 404 for every variable, not only for correlators (it used to be folded into HTTP 400). The check runs in the REST controller only.
- **Correlator pattern and action variable writes** — `PUT /api/v1/objects/by-path/variables` for `patternType` and `actionType` on a `CORRELATOR` now accepts only the declared names, the same check used when the correlator is read. An unknown name is rejected with HTTP 400 and the stored value stays unchanged. `SEQUENCE`, `EVENT_CHAIN` and `WINDOW` are also rejected when the stored window or second event would not pass create. A blank `eventName` or one with surrounding whitespace is rejected, and on `SEQUENCE` it must differ from `secondEventName`. Changing `actionType` or `actionTarget` is checked against the other field with the create rules: webhook URL safety, fire event on the object path, report, workflow, and `SET_VARIABLE` assignment (`=`, object path, variable). Writing `targetObjectPath` re-checks `FIRE_EVENT` and `SET_VARIABLE` against the new object, and a non-string `patternType` or `actionType` is rejected. Because each write is checked against the stored value of the other field, an action type and its target cannot be switched to an incompatible pair one variable at a time: change them together with a correlator update (the console correlator editor does). The check runs in the REST controller only.
- **Event filter pattern variable writes** — `PUT /api/v1/objects/by-path/variables` for `eventNamePattern` and `sourceObjectPathPattern` on an `EVENT_FILTER` now applies the same rule as filter create/update. A blank value, including a string of spaces, and a `null` or non-string value, are rejected with HTTP 400 and the stored pattern stays unchanged; a non-blank pattern is still stored.
- **Event filter severity variable writes** — `PUT /api/v1/objects/by-path/variables` for `minSeverity` and `maxSeverity` on an `EVENT_FILTER` now applies the same rule as filter create/update. A value outside 0..100, or a write that would leave the minimum above the other bound already stored on the filter, is rejected with HTTP 400 and the stored range stays unchanged; 0 and 100 remain allowed.
- **Application SQL logins: hardening of generated DDL (CodeQL "query built from user-controlled sources")** — follow-up to the application SQL confinement. An application id must match `[A-Za-z0-9._:-]{1,64}`: `POST /api/v1/applications` and `POST /api/v1/applications/{appId}/deploy` (and bundle validation) answer HTTP 400 for any other id, such as one with a quote, backslash, space or more than 64 characters, and nothing is registered. Every id already registered, in the reference apps, example bundles and tests, satisfies the pattern. An already stored id that does not match is left out of that schema's `application_outbox` view with a warning instead of being written into the view definition. On PostgreSQL the quoted identifiers and literals in login, schema, ownership and outbox-view DDL (and the schema switch of the application connection, quoted once per login) now come from the server (`quote_ident`, `quote_literal`), so they no longer depend on `standard_conforming_strings`; mixed-case schema names are folded to lower case everywhere, as unquoted names always were. A schema name that is an SQL keyword now provisions on the confined login path only: the plain session path (application SQL on the platform connection when isolation is off or unavailable) and the migration rollback still use unquoted names, so keyword schema names stay unsupported there. H2 keeps allowlisted names unquoted, because quoting would change their case; the database confirms each name (`REGEXP_LIKE`) and returns it, and returns the password literal quoted (`'` doubled), so on neither database is a statement assembled from raw input. The SCRAM-SHA-256 verifier and the H2 login password are format-checked before they are put into a statement. `ApplicationSchemaSupport.quoteIdentifier` is renamed `requireSimpleIdentifier` (it validates and never quoted anything) and now refuses names longer than 63 characters; the new `requireExistingSimpleIdentifier` keeps the same allowlist without that cap for schemas and tables that already exist (switching to a schema, dropping a tenant schema, rolling back a migration), so a 64-character schema name stored before the limit (the column allows 64) stays usable on H2; on PostgreSQL such a name is cut to 63 characters, as the server always did, before it is checked and quoted. A new explicit `schemaName` over 63 characters is refused with HTTP 400 unless the application is already registered with that exact name, and re-registering without a `schemaName` keeps the stored one. The default schema name `app_<id>` of an application registered from now on, with an id whose sanitized form is longer than 59 characters, used to exceed the PostgreSQL identifier limit and be truncated by the server; it is now shortened with a hash suffix, and names up to 63 characters are unchanged. No other behaviour change for valid inputs.
- **Driver catalog readiness & `STUB` label consistency** — rewrote `tools/driver-stubs/generate-driver-catalog-docs.py` to derive all 163 rows (`113 PRODUCTION`, `50 BETA`, `0 STUB`) directly from `tools/driver-readiness-audit.py` and Java `DriverMetadata` (plus `--check`), updated `tools/driver-readiness-audit.py` to parse `EnumSet` constants such as `POLL_WRITE_OBSERVED` instead of substring-matching `"OBSERVED_AT"`, and regenerated `docs/en/drivers.md`, `docs/ru/drivers.md`, and `docs/en/object-functions.md` / `docs/ru/object-functions.md` §2.13 (all 27 script steps).
- **Tenant isolation: event journal purge** — a path containing `_` or `%` is matched literally (LIKE wildcards are escaped); previously such paths were rejected with HTTP 400. `POST /api/v1/events/journal/purge` from a tenant account is limited to the tenant subtree; a blank path or an ancestor such as `root` means the whole tenant, other paths outside it are refused.
- **Tenant isolation: blueprints** — the catalog stays global and only platform accounts change it (tenant accounts get HTTP 403 on create, update and delete). A platform account can restrict a blueprint to one tenant with the `ownerTenantId` parameter (an unknown tenant id is rejected with HTTP 400): other tenants do not see it in `/api/v1/blueprints`, the typed blueprint APIs, get, by-name or instance lists, and cannot apply or instantiate it; unrestricted platform blueprints stay readable for every tenant. The same rule applies to `templateId` on object create and to the agent's blueprint tools. A blueprint extends (`extendsBlueprintId`) only unrestricted platform blueprints or blueprints of its own tenant. An application bundle never updates a tenant-restricted blueprint of the same name, and `ownerTenantId` in bundle parameters is ignored.
- **Core tenant object tree isolation** — enforced strict per-tenant isolation directly in `ObjectTreeTenantContext` and `ObjectTree` (`register`, `updateNodeType`, `resolveVisiblePath`, `requireVisiblePath`, `findByPath`, `findById`, `ensureParentLink`, `childrenOf`, `findByPathPrefix`, `findByTypes`, `findCandidates`, `all`, `resolveChildPath`, `delete`), `TenantTreeScopeFilter`, `ObjectWebSocketHandler`, and owner-path scoping across background/async engines (`AlertRuleService`, `BindingRuleEngine`, `EventCorrelatorService`, `EventFilterObjectService`, `ProcessProgramRunner`, `PlatformSchedulerService`, `PlatformJobWorkerScheduler`, `WorkflowService`, `WorkflowInstanceControl`, `WorkflowCronTriggerService`, `WorkflowEventTriggerIndex`, `WorkflowRetryScheduler`, `WorkflowWebhookIndex`, `MqttGatewayIngressDispatchService`, `AnalyticsEngineService`, `AnalyticsTagCatalogService`, `EventFrameVariableChangeListener`, `AlarmShelfService`, `AlarmShelfApprovalService`, `ObjectPathPattern`). Tenant callers are confined to `root` and `root.tenant.<id>.platform.*` with transparent `root.platform.*` virtual-root translation; foreign tenant paths, global paths, navigation stubs (`root.tenant`, `root.tenant.<id>`), malformed paths (empty segments such as `..` or a trailing dot, control characters, a tenant id segment with whitespace or a slash), and cross-tenant `byId` lookups resolve as not found (`ObjectNotFoundException` / HTTP 404). Global `admin` retains unscoped full-tree visibility, while tenant-owned objects evaluated in background/scheduler threads are confined to their own tenant partition. The review follow-up also covers: tenant ids are no longer lower-cased by the scope (mixed-case tenant paths keep working for background rules); `AnalyticsTagCatalogService.countHistoryEnabledVariables` escapes `_` and `%` in `LIKE`; `ObjectManager.syncPathFromDatabase` / `reloadPathFromDatabase` / `syncVariableFromDatabase` canonicalize the path in the caller's scope and ignore invisible paths before the unscoped sync; the active scope is carried into Spring MVC async processing (`Callable`, async dispatch), `@Async`, the analytics query pool, agent runs and SSE progress polling, and pooled worker threads always get their previous scope back. The independent review follow-up also covers: events of global objects no longer reach tenant users through `GET /api/v1/events`, event filters, WebSocket delivery or federation (the ACL check no longer treats a stored global `root.platform.*` path as the caller's own tenant path); a tenant `POST /api/v1/blueprints` with the name of a global blueprint no longer deletes the global definition; object names with spaces, `/` or `\` are accepted again, and an `object_nodes` row with a malformed path is skipped with an error log instead of stopping the tree load; `DELETE /api/v1/objects/by-path` on a user or role path applies the same tenant and admin checks as the users and roles APIs (a tenant admin can no longer delete another tenant's users); the WebSocket handshake resolves the tenant like HTTP requests, including the OIDC tenant claim (`ispf.tenant.oidc-tenant-claim`).
- **Web console Dependabot npm pins** — overrides bump `cross-spawn` to **7.1.0** (Dependabot #154 / GHSA-ghv9-86vm-4v8m) and `glob` ^13/^14 / `workbox-build` nested glob to **14.0.7** (Dependabot #153 / GHSA-qxr8-q827-836c). Guava alert #135 dismissed: runtime already forced to `33.8.0-jre`.
- **Correlator window variable writes** — `PUT /api/v1/objects/by-path/variables` for `windowSeconds` on a `CORRELATOR` now applies the save-time window rule. A negative value, or a value outside the `int` range, is rejected with HTTP 400 (`windowSeconds must be >= 0` / `windowSeconds must be <= 2147483647`); `0` is also rejected for `SEQUENCE` and `WINDOW` patterns (`windowSeconds must be > 0 for <PATTERN> pattern`), where a zero window collapses. The stored value stays unchanged on rejection; `0` is still accepted for the other patterns. The check runs in the REST controller only, other write paths are not covered. Other correlator variables are not validated by this change.
- **Alert trigger message variable writes** — `PUT /api/v1/objects/by-path/variables` for `triggerMessage` on an `ALERT` rule now compiles the expression with the same check as rule create/update. An unreadable message is rejected with HTTP 400 `triggerMessage: Invalid expression: …` and the stored value stays unchanged; a blank message is still allowed. Only the variable write path is closed: a message that was already stored in an unreadable form is not repaired, and the rule still fails to render it when it fires, so fix or clear such messages by hand.
- **Alert target variable writes** — `PUT /api/v1/objects/by-path/variables` for `targetObjectPath` on an `ALERT` rule now requires an existing object, the same `ObjectManager.require` check as rule create/update. A missing path is rejected with HTTP 404 `Object not found: …` and the stored value stays unchanged; the raw value is checked and stored as sent (a path with leading or trailing spaces is not found), and a non-string or `null` value is rejected with HTTP 400 `targetObjectPath must be a string`. Only the variable write path is closed: alert rules already saved with a target that does not exist are not fixed by this change.
- **Alert rule timing variable writes** — `PUT /api/v1/objects/by-path/variables` for `delaySeconds`, `pollIntervalMs` and `deactivateDelaySeconds` on an `ALERT` rule now rejects a negative number (or numeric string) with HTTP 400 and keeps the stored value, the same rule that rule create/update already apply on save. Zero stays allowed. The check runs in the same alert-rule step as the `conditionExpr` / `deactivateExpr` check (`ObjectVariableService.validateExternalAlertVariable`). Other alert variables are not validated by this change.
- **Alert watch variable writes** — `PUT /api/v1/objects/by-path/variables` for `watchVariable` on an `ALERT` rule now applies the same lookup as rule create/update: the name must exist on the rule's target object. A blank or `null` value is rejected with HTTP 400 `watchVariable is required`, a non-string value with `watchVariable must be a string`, and an unknown name with `Unknown watchVariable: …`; the stored value stays unchanged on rejection. Only the variable write path is closed: alert rules already saved with a watch variable that does not exist are not fixed by this change.
- **Alert rate limit variable writes** — `PUT /api/v1/objects/by-path/variables` for `rateLimitSeconds` on an `ALERT` rule now applies the same rule as rule create/update: a negative integer is rejected with HTTP 400 `rateLimitSeconds must not be negative`, and a value that is not an integer (text, a fraction, or a number outside the `int` range) with `rateLimitSeconds must be an integer`; `0` is still accepted. The stored value stays unchanged on rejection. Only the variable write path is closed: alert rules already saved with a negative rate limit are not fixed by this change.
- **Alert anomaly model variable writes** — `PUT /api/v1/objects/by-path/variables` for `anomalyModelId` on an `ALERT` rule now applies the same checks as rule create/update. A model id that is not loaded is rejected with HTTP 400 `Unknown anomalyModelId: …`, a non-string value with `anomalyModelId must be a string`, and clearing the id is rejected with `conditionExpr is required when anomalyModelId is empty` unless the rule already has a stored `conditionExpr` that is a safe boolean expression. The stored value stays unchanged on rejection. Only the variable write path is closed: alert rules already saved with a model that is not loaded are not fixed by this change.
- **Alert rule variable writes** — `PUT /api/v1/objects/by-path/variables` for `conditionExpr` and `deactivateExpr` on an `ALERT` rule now runs the same condition check as rule create (boolean CEL expression plus the formal-verification safety check). An unreadable expression is rejected with HTTP 400 and the stored value stays unchanged; a blank `conditionExpr` is rejected unless the rule has an `anomalyModelId`, and a blank `deactivateExpr` is still allowed. Internal writes from `AutomationTreeService` (rule create/update and legacy-table restore, including anomaly-model rules) do not go through this check and are unchanged.
- **Correlator payload filter variable writes** — `PUT /api/v1/objects/by-path/variables` for `payloadFilterExpr` on a `CORRELATOR` now compiles the expression with the same check as correlator create/update. An unreadable expression is rejected with HTTP 400 (`payloadFilterExpr: Invalid expression: …`) and the stored value stays unchanged; a blank expression and `false` are still allowed. The check runs in the REST controller only (`EventCorrelatorService.validateExternalPayloadFilter`), next to the `windowSeconds` check. Other correlator variables are not validated by this change.
- **Event filter variable writes** — `PUT /api/v1/objects/by-path/variables` for `filterExpression` on an `EVENT_FILTER` now compiles the expression with the same check as filter create/update. An unreadable expression is rejected with HTTP 400 and the stored value stays unchanged; a blank expression is still allowed (the filter matches every event). Other filter variables, including `minSeverity` and `maxSeverity`, are not validated by this change.
- **Event filter window variable writes** — `PUT /api/v1/objects/by-path/variables` for `timeWindowMs` on an `EVENT_FILTER` now applies the same bounds as filter create/update. A negative value or a value above `Integer.MAX_VALUE` (2147483647) is rejected with HTTP 400 (`timeWindowMs must not be negative` / `timeWindowMs must not exceed 2147483647`) and the stored window stays unchanged; `0` stays allowed. Both checks (`filterExpression` and `timeWindowMs`) run through `EventFilterObjectService.validateExternalVariable`.
- **Driver DDK template version** — `packages/ispf-driver-ddk/template/gradle.properties` sets `ispfVersion=1.0.19` to match the platform `version`; it was left at `1.0.0` after the 1.0.19 release and `DriverDdkTemplateTest` failed in the `driver-packs` job.
- **Report variable writes** — writing report `maxRows` rejects non-positive numbers and numeric strings (same rule as definition save). `refreshIntervalMs` on dashboard/mimic/report also rejects non-positive numeric strings and values above `Integer.MAX_VALUE`.
- **Report definition validation** — save/deploy reject a blank title, blank column `field`, blank parameter name (names are trimmed), non-scalar `defaultParameters`, and a `dataSourcePath` that is not an existing `DATA_SOURCE` (tenant allow first, then lookup on the canonical path; run/list keep allow-only so a deleted source does not break list/run). Report SQL rejects stacked statements (`;`) outside quotes/comments; a trailing `;` is stripped on validate/store/run.
- **Expression call/fire/query ReDoS** — `call` / `fire` / `queryRows` / `queryScalar` platform bindings use possessive argument captures so unsuccessful inputs (e.g. `call(a` + long spaces without `)`) stay linear. Blank trailing args such as `call(fn, )` and `queryRows( )` still match; consumers trim.
- **SQL binding refresh mode** — create/update reject a `refresh` value other than `manual`, `on_schedule`, `on_event`, `on_function_success` (case-sensitive) or the legacy alias `interval`, with HTTP 400 `SQL binding refresh must be manual, on_schedule, on_event, or on_function_success`; blank still means `on_schedule`. Compatibility: a bundle/tree deploy with an unknown or wrong-case `refresh` (for example `MANUAL`) now fails with 400 instead of silently becoming `on_schedule`. A bad value already stored still reads as `on_schedule`.
- **Dashboard context binding path** — create/update require a context `target.path` under `selection` / `params` / `widgets` with at least two segments (JSON path under `@dashboardContext`). Paths are trimmed on save. Object-tree paths such as `root.…` and single-segment roots are rejected on live save. Blueprint sync/detach (`saveRulesAllowingUnresolvedPlaceholders`) keeps legacy bad roots and `${…}` template paths so sibling rules still persist; fix or delete bad roots before the next live save.
- **SQL binding data source** — create/update require `dataSourcePath` to name an existing `DATA_SOURCE` (path is trimmed and stored trimmed; blank is HTTP 400 `dataSourcePath is required`, tenant allow check next, then lookup: a missing path is HTTP 400 `Unknown data source: …`, a non-data-source object is `Not a data source object: …`). Compatibility: an existing binding saved with a blank `dataSourcePath` can no longer be updated, even to disable it, until a data source is set.
- **Script SQL data source** — saving a script with SQL steps rejects a non-blank `dataSourcePath` that is not an existing `DATA_SOURCE` (path is trimmed on save). Blank path stays allowed (platform catalog at invoke time).
- **Migration data source** — migration create/update (`POST /api/v1/migrations`) require `dataSourcePath` to name an existing `DATA_SOURCE` (trimmed and stored trimmed; blank is rejected, then the tenant lookup check, then the object lookup). Bundle install runs the same check before any migration SQL; a failed check (missing source, wrong type, or a tenant-guard 403) leaves the deploy `PARTIAL` with the reason in `errors` instead of aborting after register. Compatibility: an existing migration saved with a blank `dataSourcePath` can no longer be updated until a data source is set.
- **Script step targets before save** — saving a script rejects ghost host variables, blank SQL / `setVar` expressions, and broken literal `queryRows` / `scan_objects` specs (template `${…}` / `$name` specs are skipped). Variable lookups use `ObjectManager.require` (cluster DB reload). `ObjectQuerySpecParser` is a Spring bean injected into the validator. Function and workflow name resolution is not required at save (bundle order / self-invoke). SQL with `;` inside literals or comments is not rejected at save.
- **Correlator alert source events** — create/update accept an event declared on an `ALERT` node (device-scoped correlators still match alert raises via `targetObjectPath` at runtime). Update re-validates source events only when trimmed `objectPath` / `eventName` / `secondEventName` actually change, so the console can disable a correlator while resending the same `eventName`.
- **Function source type blank** — `canonicalSourceType` treats `""` / whitespace as omitted (`null`), matching pre-#930 script-body behavior and bundle validators; padded known types such as `" script "` still canonicalize.

## [1.0.19] - 2026-11-29

### Added

- **Operator AI on hosted ui-packs** — every `/apps/<appId>/` HTML page gets the bottom-right assistant (`/ispf-embed/operator-agent-fab.js`). It uses the logged-in user’s Bearer and that pack’s operator-app scope, instructions, and knowledge documents. The circle stays off login and registration screens and can be dragged; the position is remembered in the browser. The platform console circles (Admin Copilot and the operator shell) use the same drag and the same remembered spot. The panel language defaults to Russian, with an RU/EN switch remembered in the browser (`data-lang="en"` forces English). Each question includes the open page’s visible table. Pack-scoped tokens may call `/api/v1/operator-apps/{appId}/agent/**` only for their own `uiPackAppId`. Emergency off switch: `ISPF_UI_PACK_INJECT_OPERATOR_AGENT=false`. Split nginx must proxy `/ispf-embed/`.
- **Virtual cluster preset** — `POST /api/v1/platform/presets/virt-cluster` installs the built-in project (three `virtual` devices, hub, overview and detail dashboards, alert `virt-cluster-error`, operator app `platform`). Docs: [docs/en/virt-cluster.md](docs/en/virt-cluster.md). A taken port 8080 is identified with `GET /api/v1/info` and `GET /api/v1/auth/config`. Those calls do not name the checkout directory. Spring profiles are `profile.activeProfiles` on `GET /api/v1/platform/effective-config` when a profile is active.
- **Start a checkout** — `AGENTS.md` and Getting started Option C give the `local` profile command for PowerShell and for bash. The API is up when `/api/v1/info` includes `version` and `/actuator/health` is `UP`. A source `bootRun` serves only the API on port 8080; `npm run dev` in `apps/web-console` serves the console on port 5173. The wrapper starts on JDK 17–27; the server runs on JDK 25, downloaded by the Foojay plugin when JDK 25 is not installed. Python 3 is required on `PATH`. `docs/http/local-session.ps1` checks driver `virtual` and starts `demo-sensor-01`. After that, demo solutions are free cards on System, tab Solutions (`https://marketplace.ispf.ai`): `POST /api/v1/solutions/marketplaces/default-publisher/listings/{slug}/install`. `operator` is 403.

### Changed

- **Alert `triggerMessage`** — create and update compile a non-blank `triggerMessage` as CEL before save (HTTP 400 `Invalid expression: …`). Plain prose without quotes no longer stores; use a string literal such as `'Temperature exceeded 80 C'`. Blank/`null` stay allowed. Already-stored plain text is left until the next write that sends the field (the console re-sends the current value on save, so editing such a rule needs a CEL message first). Example and ADR-0039 sample updated.
- **Integer JSON request fields** — `spring.jackson.deserialization.accept-float-as-int` is `false`. A floating-point token for an `Integer`/`int` field (`ttlMinutes`, `delaySeconds`, …) is HTTP 400 `Invalid JSON request body` instead of silent truncation. Whole-number tokens such as `2` still deserialize. Tokens with a decimal or exponent (`2.0`, `1e2`) are also rejected, even when the numeric value is whole — clients that emit floats for integers must send a JSON integer. The Spring HTTP mapper is affected (pack manifests, federation payloads, dashboard JSON, NATS/Redis via that mapper); code that builds `new ObjectMapper()` / `new JsonMapper()` without disabling the feature still truncates.

### Fixed

- **Correlator source events** — create/update reject an `eventName` / `secondEventName` that the target object does not declare (before save). Paths and event names are trimmed on save so padded values cannot pass validation and then fail to match at runtime. Update re-checks source events only when `objectPath`, `eventName`, or `secondEventName` change, so a correlator whose event later disappears can still be disabled. Unknown object paths are rejected for all action types (not only FIRE_EVENT / SET_VARIABLE).
- **MariaDB Connector/J** — pin `org.mariadb.jdbc:mariadb-java-client` to **3.5.11** (BOM `mariadb.version` + force/eachDependency) for Dependabot #148–#151 (CVE-2026-119210 / 119276 / 119280 / 119281). Drop when Boot manages ≥ 3.5.11.
- **Hosted ui-pack WASM CSP** — `/apps/<appId>/` CSP `script-src` now includes `'wasm-unsafe-eval'` so WebAssembly packs (Freedoom / DOOM) can compile. Still no `'unsafe-eval'`. ADR-0073 and nginx `/apps/` samples updated.
- **Binding event rules** — an `event` rule whose condition was true emitted its event on every pass of the rule chain until the 8-pass limit stopped the chain with an error, and did the same on every later activation. A rule with a non-blank `condition` now emits once when the condition becomes true and again only after an activation finds it false. Cascades from the object's own writes, later telemetry updates, rule saves, and a restart do not emit it again; the armed state is kept in `@bindingState`. An `onEvent` / `onEventRef` event or a `periodicMs` tick emits each time the condition holds, and a rule with a blank condition emits once per activation. Docs: [docs/en/bindings.md](docs/en/bindings.md).

## [1.0.0] - 2026-11-16

First stable platform tag. This release contains `main` after `v0.9.208`. From 1.0.0, minor and patch releases stay backward compatible for the documented HTTP `/api/v1` surface and the driver SPI ([ADR-0064](docs/en/decisions/0064-release-compatibility-lts.md)).

### Added

- **Driver template outside this repository** — `./gradlew publishDdkApi` publishes `com.ispf:ispf-core` and `com.ispf:ispf-driver-api` to the local Maven repository at the `version` in `gradle.properties`. `packages/ispf-driver-ddk/template/` is a Gradle build that resolves those coordinates (`ispfVersion` must match). `gradle assembleDriverPack` writes `build/driver-pack/ispf-driver-acme-widget/`. A driver that stays in this tree is still a `packages/ispf-driver-*` module plus a `gradle/driver-packs.json` row. Docs: [docs/en/driver-ddk.md](docs/en/driver-ddk.md).
- **CLI day-1** — `ispf login` stores a local-profile token in `~/.ispf/credentials.json` (mode 0600 where the OS allows it) and does not print it. `ISPF_API_TOKEN` overrides the file; a saved token is ignored when `ISPF_BASE_URL` differs. `ispf doctor` checks `/api/v1/info`, `/actuator/health`, the token, and that driver `virtual` is registered. `ispf --version` prints the CLI version. `validate`, `diff`, and `deploy` use the saved token. The bundle CI template runs `ispf validate --local --strict` when no server URL is set, and `--app --strict` when it is. Docs: [tools/ispf-cli/README.md](tools/ispf-cli/README.md).
- **First-session troubleshooting** — [docs/en/troubleshooting.md](docs/en/troubleshooting.md) and [docs/ru/troubleshooting.md](docs/ru/troubleshooting.md) cover a closed port, the wrong Spring profile, rejected `admin` / `admin`, a missing `virtual` driver, MQTT on the local profile, `LOGIC_HOST_DEVICE`, and an empty trend. The known-limitations pages lead with what an evaluation laptop does and does not include. Russian known-limitations now carries the same sections as English.
- **Evaluate compose** — `deploy/docker-compose.evaluate.yml` starts `ghcr.io/iot-solutions-ru/ispf-server:latest`, Mosquitto, and the lab Modbus TCP fixture. Ports are bound to `127.0.0.1`. Inside the compose network the slave is `modbus:502` (laptop port `5502`) and an `mqtt` device uses `brokerUrl` `tcp://mosquitto:1883` (anonymous, no TLS, not a plant network). Holding registers 0..2 are seeded `0x1111`, `0x2222`, `0x3333`. The root `docker-compose.yml` still does not start ISPF.
- **Lab without a PLC** — [docs/en/lab-without-plc.md](docs/en/lab-without-plc.md). `ispf deploy` accepts a `bundle.json` file. The page deploys `lab-training` and `lab-mqtt-temperature`, starts the root-compose Mosquitto and the lab Modbus TCP fixture, and shows the driver `configure` calls. `metadata.broker` in the MQTT bundle is not a driver setting.
- **Local session requests** — `docs/http/local-session.http`, `local-session.ps1`, and a Postman collection call auth config, login, info, health, the driver list, and `demo-sensor-01`. The `.http` file and `local-session.openapi.yaml` also call `/bundle/validate` and deploy. The script (`-BundlePath`) deploys only (the server validates before apply). `/v3/api-docs` and `/swagger-ui.html` stay 404. `POST /api/v1/drivers/runtime/start` needs developer or admin; `operator` is 403.
- **Evaluation drivers in the release** — the portable zip and the GHCR image include the `syncDevDriverPacks` set under `drivers/` (`virtual`, `modbus`, `mqtt`, `http`, `jdbc`, and the rest of that small set). Launchers set `ISPF_DRIVER_PACKS_DIR` when it is unset. Deleting `data/` does not remove the packs. OPC UA, SNMP, and the rest of the 160+ catalog stay out (`syncAllDriverPacks` or an air-gap bundle). Release asset: `driver-packs-dev.tar.gz`.
- **WebSocket TLS** — the `websocket` driver setting `useTls` wraps the RFC6455 socket in TLS. Empty or `false` keeps the plain socket. `caCertPath` is an optional PEM file trusted together with the JVM trust store. The configured port stays as written; public wss servers usually use 443.
- **Bubble chart axis limits** — the chart editor accepts an optional minimum and maximum for the horizontal and vertical axes. Empty limits follow the points. Both ends of an axis keep that axis fixed.
- **Copy a function on the same object** — the Functions tab saves a second function under a new name. The copy keeps the schemas, body, data source, version, and invoke roles. Callers that name the source stay on the source. The dialog requires a free name.
- **Modbus typed register decode** — `modbus-tcp` / `modbus-rtu` / `modbus-udp` point mappings accept `INT16`/`UINT16`/`INT32`/`UINT32`/`FLOAT32`/`DOUBLE` with byte order `ABCD`|`BADC`|`CDAB`|`DCBA` (e.g. `1:HOLDING:0:FLOAT32:BADC`). Legacy mappings without a data type stay RAW. Docs: [drivers](docs/en/drivers.md).
- **Copy a variable on the same object** — the Variables tab creates a second variable under a new name. The copy keeps the schema, current value, read/write flags, roles, and history settings. Historian samples and bindings that name the source stay on the source.
- **Import one exported node into a catalog folder** — folder lists under `root.platform` offer Import from JSON. The file must be a subtree export with exactly one node. The path inside the file is ignored; the operator enters the new name, and the object is created in the open folder. Import into a mixin, instance-type, or singleton catalog registers a blueprint, copying the definition when the source blueprint is on this server. `POST /api/v1/platform/backup/import-node?parentPath=&name=`. In-place subtree restore is unchanged.
- **Effective configuration (Wave 1B)** — `GET /api/v1/platform/effective-config` exposes resolved replica profile and pool min/max snapshot ([0033](docs/en/decisions/0033-prod-idle-demostand-tuning.md)); demostand docs prefer named profiles over ad-hoc per-tier env.
- **Hosted ui-pack CSP and scoped token (ADR-0073 Wave 2A)** — `GET`/`HEAD /apps/<appId>/` sends a conservative `Content-Security-Policy` plus `COOP`/`CORP`. Claim `uiPackAppId` (local mint `POST /api/v1/security/ui-pack-tokens`, or an OIDC access-token claim) may call `POST /api/v1/bff/**` for that app and cannot call admin APIs. Partner `uiPackTrust` login is 403 when Referer, `X-ISPF-Ui-Pack-App`, or `ISPF_UI_PACK_CTX` cookie identifies the pack. Residual: rare no-cookie stripped-signal path; Cosign / separate pack origin not claimed.
- **Excellence gap ADRs 0068–0076** — backup/DR tiers, cluster consistency, N→N+1 upgrade gate, northbound/UNS, edge fleet lanes, ui-pack trust, historian quality persistence, OTel/SLO taxonomy, external secrets providers (KMS/HSM/GOST non-claims). Docs-only honesty contracts; implementation residuals explicit.
- **Platform security model (ADR-0066)** — accepted decision record for auth → RBAC → tenancy → object/MEMBER ACL → federation channel ceiling → secrets layers; hard rules and honesty table; pointers from `security.md` / `multi-tenant.md` (no runtime change).
- **Historian sample quality (ADR-0074, Wave 2B)** — nullable `quality` on `variable_samples` (Flyway `V94`); jdbc write/read round-trips `GOOD` / `UNCERTAIN` / `BAD` (`HistorianQualityPersistenceTckTest`). Null stays unknown, not GOOD. ClickHouse bootstrap adds the column; `HistorianQualityClickHouseTckTest` round-trips quality when `ISPF_CLICKHOUSE_QUALITY_TCK=true` (not default CI). Cassandra/Scylla stays experimental and does not store quality. Failed ClickHouse dual-write increments `ispf.historian.dual_write.secondary_failures`.
- **Bundle upgrade lab gate (ADR-0064 Wave 2)** — `BundleUpgradeCompatGateTest` validates catalog `marketplace-demo` at `formatVersion: 1`, rejects unsupported formats, and redeploys via local marketplace install; docs [release-upgrade](docs/en/release-upgrade.md). Honesty: lab only — not cluster image N→N+1.
- **Secrets-key envelope + rotation (ADR-0065)** — new ciphertext uses `ispf1.<keyId>.<base64>`; legacy Base64 still decrypts; `ispf.security.secrets-previous-key` for dual-read; `POST /api/v1/federation/secrets-key/reencrypt` rewrites vault + federation rows; DATABASE UI key change re-encrypts in place instead of requiring agent deletion.

### Changed

- **Variable schema can be edited** — the variable dialog edits fields of an operator variable. Rows keep values for fields of the same type; removed fields drop out of the current value; new fields are empty. Historian samples stay as stored. Driver, catalog, and reserved variables stay fixed. Applying the blueprint again can restore the catalog schema.
- **Driver form keeps an in-progress edit** — live point updates no longer replace `driverConfigJson` and `driverPointMappingsJson` on the Driver tab. Those fields refresh from the server when the binding itself changes.
- **WebSocket raw reply** — point mapping `@raw` stores the text frame used for that poll. In subscribe mode it is the chosen publish message.
- **Catalog schema variables stay on the node** — variables of a built-in platform schema (dashboard, data source, schedule, alert, workflow, and the other catalog object types, including blueprint `blueprintType` and `suitabilityExpression`) cannot be deleted from the Variables tab. A variable the operator added on the same object can still be deleted. The same name on a custom or device object stays deletable.
- **Schedule function is chosen from the object** — New schedule and the schedule editor list the functions of the selected object instead of a free-text name.
- **Catalog folder names stay folders** — a path counts as a migrations, reports, schedules, bindings, functions, or screens catalog only at `root.platform.{leaf}`, `root.tenant.{id}.platform.{leaf}`, or `applications.{appId}.{leaf}`. An object named `migrations`, including a singleton blueprint, keeps its own type and can be deleted.
- **Blueprint import target** — a node imported into a mixin, instance-type, or singleton catalog keeps a `CUSTOM` or `DEVICE` target. Any other source type, such as a migration, becomes `CUSTOM`. The blueprint kind still comes from the folder.
- **Deleting a blueprint catalog object releases its name** — removing the tree node also drops the blueprint definition. Creating the same name again no longer returns 409 `Model already exists` after the node is gone.
- **Customer demostand playbook** — [customer-demo-playbook](docs/en/customer-demo-playbook.md): 30–60 min show-the-customer agenda (MES live · OT+HMI+air-gap); linked from learn / demostands / vps-demostand. Not engineer Path A/B.
- **Air-gap RSA signed gate default** — `deploy/docker-compose.air-gap.yml` defaults `ISPF_LICENSE_ENFORCE` / `REQUIRE_SIGNED_BUNDLES` to `true` and `SPRING_PROFILES_ACTIVE=prod`; `air-gap-apply.sh` warns if the public key is missing. Evidence stub [air-gap-signing](docs/evidence/air-gap-signing/README.md); smoke `deploy/tools/air-gap-signed-gate-smoke.sh`. **Cosign / image publisher signatures remain Gap** (not claimed). Scorecard air-gap 7.7→7.8.
- **Ship-canon HTTP deploy gate (ADR-0060)** — `POST /api/v1/applications/{appId}/deploy?strict=true` validates with ship-canon before apply and returns **400** (`shipCanon: true`, `deployed: false`) when `LOGIC_HOST_DEVICE` is ERROR. Default deploy unchanged (authoring WARNING). CLI: `ispf deploy --strict` (dry-run + deploy `?strict=true`).
- **ADR tension claim sync** — [adr-tension-resolution](docs/en/adr-tension-resolution.md) marks Waves **1B / 1C / 2A / 2B** Closed (2B Closed Partial for CH opt-in); drops stale “omitted Referer still logs in” residual; scorecard openness gap text and 0054/0073 honesty align. Scores unchanged.
- **ADR tension Wave 3 (ops/docs)** — [field-c1-evidence-checklist](docs/en/field-c1-evidence-checklist.md) and [docs/evidence/field-c1/](docs/evidence/field-c1/README.md) template (FIELD=0 until named customer plant); [0076](docs/en/decisions/0076-external-secrets-providers.md) reaffirms provider SPI only under named tender; [adr-tension-resolution](docs/en/adr-tension-resolution.md): breadth vs depth stays Planned with ops Done-when, external KMS Closed as policy non-claim.
- **ADR honesty pass («поправить» → strong)** — Accepted/Proposed ADRs 0003, 0006, 0008, 0013, 0025a, 0031, 0033, 0035, 0039, 0042, 0045, 0054, 0056, 0060 gain Done/Partial/Gap tables, stale claim cleanup, and links to successor ADRs (0072–0074, 0032, 0051). Docs-only; no runtime change.
- **ADR status pass («статус» → strong)** — 0016a/b alias citation + commercial packaging honesty; 0019 dated status + phase-3 Partial; 0025b explicit **experimental** support tier; industry-bar framing without oversell.
- **ADR unload pass («разгрузить» → strong)** — 0005, 0017, 0026, 0027, 0046, 0049 slimmed to decisions + honesty; pool/bench/wave journals pointed at runbooks (`ai-agent`, `load-testing`, `lab-event-journal-stress`, tutorials).
- **ADR tension resolution (Wave 0)** — [adr-tension-resolution](docs/en/adr-tension-resolution.md): Closed vs Planned table; AGENTS / application-principles / 0060 align authoring WARNING vs ship ERROR.
- **Bundle `formatVersion` + release policy (ADR-0064)** — optional integer `formatVersion` on application manifests (omit ⇒ `1`); validate/deploy reject unsupported formats; pull-from-tree writes `1`. ADR covers platform compatibility / LTS intent and Flyway expand/contract.
- **ADR registry hygiene** — duplicate numbers tagged as aliases (**0016a/b**, **0025a/b**); ADR-0011 terminology aligned to MIXIN/INSTANCE/SINGLETON; ADR-0037 + PostgreSQL Flyway README document `V1` + incremental `V71+`; statuses for 0038/0039 Accepted; ADR-0049 wave 4 vault marked partial; ADR-0053 records YARG/docx4j removal; stale MCP/ClickHouse “future” claims closed; scorecard DNP3 BETA → PRODUCTION poll-only (ADR-0057); RU mirrors added for 0055–0057 and 0060–0062; Dependabot docx4j ignore removed.
- **Application Git lifecycle (ADR-0063)** — Connect / Disconnect / Status / Pull release → deploy / Push tree → PR (GitHub/GitLab Contents + Pulls/MR APIs, vault PAT, deploy history `source=git` + sha). Console Git tab. Docs: `applications.md`, learn Path B, anti-patterns ship checklist.
- **Binding `target.kind`** — unknown kinds are rejected instead of silently becoming `variable`.
- **Solution canon in bundle validation** — `LOGIC_HOST_DEVICE` (a function hosted on a DEVICE, or a SINGLETON blueprint with `targetObjectType=DEVICE`) was an ERROR, so validate/deploy returned `status: ERROR` and the agent judge sent a working solution back to REWORK. It is now a WARNING that names the canonical host (SINGLETON hub or INSTANCE twin) and does not block deploy. Bundles under `examples/` still must carry no `LOGIC_HOST_DEVICE` (`ExamplesBundleValidationTest`). ADR-0060 W1 amended.
- **Mixin attachments in Web Console** — the mixin editor Actions block lists objects from `GET /api/v1/blueprints/attachments` (filtered by the current blueprint), including empty “not applied anywhere”, click-to-select path, `attachedAt`, and merge warnings. `/instances` stays on INSTANCE Upgrade only. Object inspector Applied blueprints enrich MIXIN rows with `attachedAt` / warnings via `?objectPath=`.
- **Object path fields** — screens that asked for an existing object path as plain text now use the tree picker (`ObjectPathField`): mixin Apply and instantiate parent (with “use selected object”), schedules, SQL binding target and trigger, create-object schedule and migration data source, script step paths, BPMN `objectPath` / `workflowPath` / `targetObject`, process-program target, mimic action path, widget workflow / dashboard / mimic / event-prefix paths, and the alarm-bar folder prefix. Typing a path still works. Expressions, driver JSON, and read-only paths stay text. Federation remote path stays text because that object is on the peer, not in the local tree.

### Fixed

- **JDBC multi-row read** — a `jdbc` point keeps every row of the SELECT, up to `maxRows` (default 100, ceiling 1000). A single column is `value` on each row. An empty result stays one blank `value`.
- **JDBC reconnect** — when `connect()` fails for a reason other than configuration, the `jdbc` driver keeps its poll timer and tries `connect()` again. The wait grows from 5 seconds to 60 seconds. A query that finds the session closed drops it and uses the same wait. A session that is still open after a query error stays open. A name that does not resolve does not retry.
- **JDBC in the local driver set** — `syncDevDriverPacks` (the default `bootRun` set) includes `ispf-driver-jdbc`, so the create-device dialog lists `jdbc`.
- **WebSocket reconnect** — when `connect()` fails for a reason other than configuration, the `websocket` driver keeps its poll timer and tries `connect()` again. The wait grows from 5 seconds to 60 seconds. A name that does not resolve does not retry. An open socket that is only quiet stays open.
- **Blueprint target type** — creating an INSTANCE or MIXIN blueprint asks for a target of CUSTOM or DEVICE. Dashboard, workflow, mimic, alert, and report are no longer offered; a singleton catalog still does not ask.
- **Device create keeps the object when the driver cannot connect** — the create dialog edits `driverConfigJson` and sends it with the device. A failed first connection no longer deletes the object; the error stays on the Driver tab.
- **WebSocket subscribe points** — with `subscribeText`, the driver sends that text after connect and maps the latest publish into points (`$.path`, array `length`, `round:<n>:$.path`). Get/set mode is unchanged when `subscribeText` is empty.
- **Marketplace free install under signed-bundle demostands** — when `ISPF_LICENSE_SIGNING_PRIVATE_KEY_PEM` was set, free installs never signed the downloaded manifest (trusted flag stayed false), so reinstall of unsigned listings (e.g. Building HVAC Reference) returned 403 under `require-signed-bundles=true`. Unsigned free downloads are trusted again so the platform can sign them before verify.
- **SCADA mimic symbol category Select** — Ant Design popups (Category dropdown, property Selects, toolbar tooltips) were portaled to `document.body` under the fullscreen editor overlay (`z-index` 15000), so the menu opened behind the dialog and looked like a dead click. Popups now mount inside the overlay.
- **Explorer catalog VISUAL_GROUP** — selecting a bundle group under Data Sources (or other catalogs) opened the SQL object / data-source editor by path heuristic and failed with “Not a data source object”. Groups now open the same child list panel as the catalog root (membership edits stay on the tree context menu “Add to group”), including Operator Apps `bundle-*` groups; path heuristics no longer override a known non-editor type.
- **Bundle pull-from-tree root / blueprints** — pull now refreshes `displayName` / `tablePrefix` / `schemaName` from the app registration and reloads `blueprints[]` from the registry by name (ADR-0063 round-trip).
- **Object `createdAt` and audit flags on load** — load reconstructed `PlatformObject` with `Instant.now()` and skipped `bindingAuditEnabled` / `functionAuditEnabled` / `eventJournalEnabled`, so the next persist rewrote `created_at` and could clear those flags. Load now passes `entity.getCreatedAt()` and restores the three flags; updates no longer overwrite a non-null `created_at`.
- **BINARY / LONG value equality** — `DataRecordValues.equal` compared `byte[]` by reference (CHANGES_ONLY historian flood); LONG fields stored raw `Integer` without coerce. Binary compares by content; LONG stores `Long`.
- **Historian / PlatformRef dangling quotes** — a single `'` or `"` in `unquote` threw `StringIndexOutOfBoundsException` (500). Length-guarded in the parser and historian compiler.
- **SQL bindings without a value** — an empty result, SQL `NULL`, a missing column, or a non-numeric value was written as `0` (application bindings: `0` / `""`), indistinguishable from a real zero. The target now keeps its last value marked `quality=BAD` (ADR-0025; trends show a gap), and `ispf.sql_binding.refresh_failures.total{reason}` counts the failure. Numeric text from a text column is parsed instead of becoming `0`. A failed query is counted (`reason=query_failed`).
- **SQL bindings: one failing query no longer stops or undoes the others** — scheduled tree bindings shared one transaction, so a failing query stopped the rest and rolled back values already written by earlier bindings, while the in-memory tree kept showing them. A failing application binding ended its scheduled run and skipped the tree bindings, and an event refresh stopped at the first failing binding. After a function commit, a failing query stopped the remaining bindings and reached the function's caller although the function had committed. Scheduled refreshes now run each binding outside a shared transaction; event refreshes from the event bus already gave each binding its own transaction. In those and in after-commit refreshes a failing query keeps the last value marked `quality=BAD` (`reason=query_failed`), any other failure is logged, and the remaining bindings still run. Deploy and manual refresh still return the error; a refresh inside a workflow step still runs in the step's transaction.
- **SQL bindings: listing no longer rewrites the catalog folder** — every scheduler tick (10 s) and every function call listed the bindings through the catalog ensure, which rewrote `root.platform.bindings` each time (a revision bump, an `UPDATE_INFO` config-audit row, and a config-change event), although the listing methods are marked `readOnly`. The write also locked the folder row until the caller's transaction committed, so concurrent workflow steps and function calls waited on each other. The catalog is ensured at bootstrap and on upsert; listing only reads (ADR-0033).
- **SQL bindings: values refreshed after a function commit are saved** — that refresh ran in the function's finished transaction, so its values reached the live tree but were never written to the database, and a restart brought back the old values; a new transaction there could wait forever on a calling workflow step whose transaction is suspended on the same thread. The commit now hands the refresh to the object-change bus, and a bus worker refreshes each binding outside the function's transaction shortly after the call returns, so the values are saved. One refresh per function runs at a time, and a commit during it makes it run once more, so an older query cannot overwrite a newer value. Like the scheduled refresh, it no longer checks the tenant data-source restriction with the caller's credentials; the restriction is checked when the binding is saved. With `ispf.object-change.async-enabled=false` or a full automation queue, the refresh still runs on the calling thread and reaches only the live tree.
- **Self-diagnostics bootstrap** — a failed ensure of the probe device / dashboard was only a `warn` ("skipped"), so an empty contour looked like a healthy dashboard. Failure now marks the probe `bootstrapStatus=error`, keeps sync off, and rejects enable with `Self-diagnostics is not ready`; `ensure-on-startup=false` marks `skipped`. The server startup chain is not aborted.
- **Periodic bindings after a failure** — a run that threw left `next_run_at` in the past, so the rule fired again on the next wake, and after 5 failures in a row (often within seconds) it was disabled for good: schedule row deleted, `enabled=false` written to `@bindingRules`. A short database outage switched periodic bindings off permanently. A failed run now moves `next_run_at` by one period, doubling per further failure up to `max(periodicMs, 5 min)` (`ispf.binding.periodic.max-backoff-ms`). The rule is never disabled; the first success restores the period. `ispf.binding.periodic.max-consecutive-failures` is removed.
- **Dependabot GHSA stream (Netty / source-map-js)** — transitives still resolved Netty 4.1 below 4.1.137.Final (SNI / codec DoS) and `source-map-js` 1.2.1 in symbol-import / symbol-pack-isa. Root `eachDependency` now lifts Netty 4.1 → **4.1.137.Final** and 4.2 → **4.2.18.Final**; the tools override `source-map-js` **1.2.2**. Moquette GHSA wants **0.18.1**, which is not on Maven Central (latest published is **0.17**, test-only broker); not pinned. Kotlin Gradle Plugin fix is only **2.4.20-Beta1** — not taken.
- **Singleton instance from Web Console** — `GET /api/v1/singleton-blueprints/{id}/instance` created the hub through `BlueprintEngine` only, so the blueprint's binding rules, `sqlBindings`, and `alertRules` were not materialized, unlike the agent's `ensure_singleton_instance`. Both now go through `BlueprintApplicationService.ensureSingletonInstanceWithRules`; a contribution failure is 400 with the message.
- **Alert rules: one failing rule no longer stops the rest, and no double raise** — an exception other than an uncomputable condition or a missing object (a storage error, for example) aborted the remaining rules of the same variable change or poll tick, and two workers could evaluate one rule at once, both raising it or interleaving its sustain and latch timers. Each rule is now evaluated under its own lock and in isolation: a failure is logged and counted in `ispf.alert.rule_failures.total{reason=condition|error}` (System metrics → Alert rule failures), the other rules still run, and the rule is not disabled. A state change made while the runtime flusher was writing the rule is no longer marked clean and lost; the next flush writes it.
- **Script functions saved on the tree** — `PUT /api/v1/objects/by-path/functions` and the agent's `deploy_tree_function` stored any script body, so an unknown step or a missing `return` surfaced only at invoke. Script bodies are now checked on save by the same `FunctionScriptValidator` as bundles (400 / `status: ERROR` with the step message). Expression, object-query, pulse, and Java functions are unchanged.
- **Agent knowledge: MES reference and function host** — the MES playbook, the lite plan, and the MES walkthrough pointed BFF calls at `root.platform.devices.demo-sensor-01`, while the reference functions live on the SINGLETON hub `root.platform.singleton-blueprints.mes-reference-hub-v1`; the walkthrough curl failed. The functions guide deployed a Java `checkThreshold` on a DEVICE, against P6 (threshold → ALERT + CEL). They now name the hub, and the Java example is an on-demand `pumpEfficiency` on a hub.
- **MES reference dispatch dashboard** — List / Start / Complete widgets invoked `mes_*` on `demo-sensor-01`, so the operator buttons missed the functions. Widgets now bind to `mes-reference-hub-v1` (bundle 1.0.2). Alert rules and the event journal stay on the rack device.
- **Workflow cron triggers on a cluster** — the cron poller took a one-shot lock (`tryAcquire`, not renewed in the background) and released it after each tick, so a tick longer than the 60 s TTL let another replica take the lock and start the same due workflows again. The poller now runs under the sticky `LeaderLock.runIfLeader` lease, which is renewed while the tick runs, and stops before the next workflow once `isHeld` turns false (ADR-0028).
- **Driver `telemetryCoalesceMs`** — `DriverBinding.parsePositiveInt` treated an unparsable `telemetryCoalesceMs` as `0`, so a typo silently disabled telemetry coalescing while the operator believed a window was set. A non-numeric value now fails the driver start as a configuration error; an absent, blank, or explicit non-positive value still means coalescing is off.
- **`brace-expansion`** — the web-console npm overrides held 1.1.18 and 2.1.4, which are inside GHSA-6j4f-fj2g-mc7p, GHSA-qhr7-859c-m2p7, and GHSA-q2hr-2g5m-vwhr (stack exhaustion and quadratic brace expansion). The pins are now 1.1.21 and 2.1.7.
- **Driver JSON configuration** — `DriverBinding.parseMap` and `DriverPointMappingParser.parse` treated an unparsable `driverConfigJson` / `driverPointMappingsJson` as an empty map, so a device started with no points and no config instead of a configuration error. Invalid JSON now fails the driver start with the parse message and marks the driver `ERROR`; blank JSON still means no maps.
- **Blueprint catalogs** — Explorer create on instance-types, mixin-blueprints, and singleton-blueprints registers a blueprint of that folder’s kind. An empty blueprint no longer asks for MIXIN, INSTANCE, or SINGLETON. Target object type is asked only for INSTANCE and MIXIN (DEVICE, CUSTOM, DASHBOARD, WORKFLOW, MIMIC, ALERT, REPORT). Export follows the catalog kind; a singleton catalog does not offer export-from-object. `GET /api/v1/blueprints/by-name/{name}` for a missing registry row is 404, and the editor says the tree node was created as an ordinary object.
- **Create object under devices** — the type list is DEVICE, CUSTOM, and a visual group. Instance-type options under devices stay DEVICE.
- **Alert rule conditions** — `AlertRuleService.evaluateCondition` treated an `ExpressionException` as `false`, so a typo looked like an honest unmet threshold and the rule neither raised nor reported failure. Uncomputable `conditionExpr` / `deactivateExpr` now fail that rule evaluation with the expression text (other rules in the same fan-out still run); a computed `false` still means do not raise; orphan missing targets stay soft-disabled.
- **Binding startup** — a startup rule that hit the chain pass limit threw out of `ApplicationReadyEvent` and stopped the whole server. That object is now logged and skipped. Periodic rules already isolated the same failure. On the demostand this was `root.platform.singleton-blueprints.doom`.
- **Admin Copilot collapse** — opening the drawer called `startNewChat()`, so closing it and opening again discarded the thread. The AI button and the header × now only hide and restore the same conversation. **New chat** is the control that clears it.
- **Operator assistant** — close and reopen already kept the thread. The header now has **New chat**, which clears the messages and the session; × still only hides the drawer.
- **Workflow gateway conditions** — `WorkflowConditionFactory.evaluateExpression` treated an `ExpressionException` (and a missing trigger object) as `false`, so a typo looked like an honest false branch and exclusive gateways took the default flow. Uncomputable conditions now fail the step with the expression text; a computed `false` still skips to the next/default flow; a blank condition still means unconditional.
- **Event filter CEL errors** — `EventFilterMatcher` treated an `ExpressionException` as a miss (`false`), so a typo or invalid expression looked like an honest filter rejection and emptied `GET /api/v1/events?filterPath=` / `?expr=`. Uncomputable expressions now fail the filter application with the expression text; a computed `false` still drops the event; a blank expression still means no CEL narrowing.
- **Function invoke `inputSchema`** — invoke preferred a non-empty client schema over the descriptor, so extra fields and the client's types became the function input. Invoke now projects each row onto the descriptor `inputSchema` (drop extras, coerce types, fill a missing value the same way script coercion does). Event, driver-write, and federation payloads still accept a client schema.
- **`INTEGER` fields** — binding rules and script function output coerced any `Number` with `intValue()`, so `1.9` became `1` and values outside `int` range wrapped silently. `DataRecord` only accepted `Integer` and rejected in-range `Long`. Shared `IntegerValues.requireInt` now accepts whole numbers in `int` range (including `Long`) and rejects fractions and out-of-range values on all three paths.
- **Binding expression errors** — `BindingExpressionEvaluator.evaluate` swallowed `ExpressionException` and returned empty, so a typo in a rule expression looked like "Expression returned empty" and left the target unchanged without failing the recalc. Uncomputable expressions now fail with the expression text and engine message; a blank expression still means nothing to evaluate.
- **Binding rules surface failures** — a failed `call()` / `queryScalar()` / `queryRows()` / `fire()`, an uncomputable condition, or a truncated pass/depth chain looked like success or like an honest `false`. Those now fail the recalc with the object path and cause; nested `call()` while one is running is rejected; a computed `false` still skips the rule; a blank condition still means always run.
- **Object-query honesty** — blank or unparsable aggregate cells were treated as `0`, and a historian column failure became a blank cell so the query looked empty of samples. Blanks are skipped (a real `0` still counts); non-numbers and historian errors fail the query (member ACL denial still omits the column); `min` / `max` / `avg` over no numeric cells fail instead of returning `0`. `queryScalar` / `queryRows` no longer treat a single-quoted JSON literal as a variable path when the text contains `/` (common in `"path":"…"`); quotes are stripped before the ref-vs-JSON decision.
- **Java functions** — `bootRun` now reads the single classpath jar's manifest `Class-Path` for `javac` (fixes `classpath missing ispf-core`); invoke projects the result onto `descriptor.outputSchema()` like script functions (drop extras, fail on missing required fields, coerce numbers). `FunctionScriptValidator` accepts Object Query step types the engine already runs (`queryRows`, `scan_objects`, `for_each_row`, `apply_query_patch`) instead of failing saves with "Unknown script step type".
- **DEVICE delete stops drivers** — HTTP / UI / bulk delete removed the tree node but left in-memory polls running; orphan `POST .../drivers/runtime/stop` then 404'd while writing `driverStatus`. Delete stops every active driver under the path (including children) first; orphan stop / queued polls no longer require the tree node.
- **BPMN due timers and work queue** — boundary and intermediate catch deadlines were registered but never fired on their own (only `POST .../instances/{id}/timer`). A leader-locked `WorkflowDueTimerScheduler` polls waiting instances (`ispf.workflow.timer-poll-ms`, default 2s); the manual endpoint remains for tests and forced fire. After a `cancelActivity=true` boundary timer, saving the instance completes orphan `OPEN`/`CLAIMED` work-queue rows whose node is no longer pending. A failed `ispf:function` on user-task complete now rejects with `WorkflowException` instead of logging and still closing the task.
- **`DOUBLE` fields** — `DataRecord` now stores any finite number as `double` (JSON integers larger than 32 bits no longer fail as "must be double").
- **`flexible` driver over UDP** — `exchangeUdpBytes` built the `DatagramPacket` with
  `InetSocketAddress.createUnresolved(...)`, which the JDK rejects (`IllegalArgumentException:
  unresolved address`), so every UDP exchange failed before the request left the host. Now resolves
  the address; covered by the new `FlexibleDeviceDriverTest` UDP loopback.
- **Marketplace install ACL** — local marketplace symbol / UI / analytics / bundle
  install and uninstall require a configurator role (developer/admin/tenant-admin);
  operators get 403.
- **Driver runtime point writeRoles** — `POST /drivers/runtime/write` honors the
  mapped point variable `writeRoles` (falls back to object `WRITE` when the
  variable is not materialised yet).
- **Automation object ACL** — `alert-rules`, `event-filters`, and `correlators`
  create/update/delete require object `WRITE`; get/list honor `READ` (+ tenant scope).
- **Data source / SQL binding object ACL** — `data-sources` and `sql-bindings` mutations
  (`create` / `update` / `execute-query` / binding `refresh`) require object `WRITE`;
  reads require `READ` (not only CONFIG role + tenant scope).
- **Driver runtime object ACL** — `configure` / `start` / `stop` / `write` /
  `catalog/import-points` require object `WRITE` (not only tenant scope + CONFIG
  role); `status` / `browse` / `poll` require `READ`. Shared catalog artifact
  mutate requires configurator.
- **Runtime settings save + restart** — System → Settings now writes sensitive
  keys (`ai.api-key`) instead of skipping them, rejects the `********` mask, and
  can schedule `ispf-server` restart (`POST /api/v1/platform/runtime-settings/restart`).
- **AI Studio chat nginx HTML 404** — OpenAI-compatible base URL without `/v1`
  (or a pasted `/chat/completions` path) posted to a host nginx and the chat
  showed the HTML 404 page. Host-only URLs now get `/v1`; gateway HTML is
  replaced with a hint plus the request URL.
- **Platform Runtime settings not applied** — Spring Boot 4 only loads
  `EnvironmentPostProcessor` from `META-INF/spring.factories`. ISPF registered
  the override loader in the Boot 3 `META-INF/spring/…EnvironmentPostProcessor`
  file, so **every** UI value in `runtime-settings.properties` (AI, database,
  messaging, drivers, cluster, …) never beat yaml/env defaults. Also drop the
  `local` profile lab LLM pin (`lab-edge.example.invalid`). HTTP errors now
  include exception type + URL; LLM client uses HTTP/1.1.
- **Auth logout AuthZ** — `POST /api/v1/auth/logout` is `permitAll` again so operators
  (and idempotent no-token calls) can revoke opaque Bearer sessions; was incorrectly
  CONFIG-gated. Evidence: [`docs/evidence/security-pentest/2026-09-09-engineering-review/`](docs/evidence/security-pentest/2026-09-09-engineering-review/).
- **Marketplace `mqtt-temperature` migrations** — aligned with `examples/lab-mqtt-temperature`
  H2-compatible SQL (`DOUBLE` / `TIMESTAMP` / PK syntax).
- **Modbus TCP/UDP/RTU `readConfig`** — prefer `DriverObject.configuration()` (keys from
  `driverConfigJson`) before device variables named `host`/`port`. Fixes lab bind where
  configure stored JSON but connect still used defaults `127.0.0.1:502`.

### Added

- **Web Console: two 2000+ line modules split into registries** (no behaviour change):
  `ispfSheetEval.ts` (2166 lines) is now a 45-line facade over `sheetEvalCore` /
  `sheetEvalTokenizer` / `sheetEvalParser` / `sheetEvalFunctions` (dispatcher) and six
  per-category function registries (`Logical`, `Math`, `Text`, `Date`, `Financial`, `Ispf`) —
  the 118-branch `invokeFunction` if-chain became `Record<string, SheetFunction>` tables;
  a characterization test replays 135 formulas captured from the pre-split implementation.
  `widgetEditorFields.tsx` (2492 lines) is now a 31-line dispatcher over
  `widgetTypeFields{Display,Chart,Data,Layout}.tsx` registries keyed by widget type (each
  renderer receives `WidgetFieldContextFor<K>` so the widget stays narrowed), plus
  `widgetFieldPrimitives` / `widgetRowNavigationFields` / `widgetDataSourceFields`; a test
  asserts the registry covers exactly the 43 types the old switch handled and mounts each.
- **Driver maturity evidence criterion (F-03)** — `DriverProductionMatrixTest` now enforces a
  mechanical bar for every `PRODUCTION` entry (`DriverMaturityEvidence`): ≥ 100 non-comment LOC of
  driver code, a `*Driver*Test` that drives the driver itself, and a verifiable peer (interop-lab
  fixture, in-process emulated peer, or transport-less driver). BETA entries that pass must be listed
  in `BETA_BY_DECISION` with a reason. `icmp`, `smb`, `wmi` demoted to **BETA** (156 PRODUCTION / 6
  BETA); `modbus-udp`, `flexible`, `webhook` got real loopback driver tests instead of parser-only
  coverage. `tools/driver-readiness-audit.py` output is now OS-independent (POSIX paths, stable pick).
- **Typed driver exceptions in the top-20 industrial drivers (F-05)** — all 204 `throw new
  DriverException(...)` sites in `virtual`, `mqtt`, `modbus-tcp/rtu/udp`, `opcua`, `opcua-server`, `snmp`,
  `bacnet`, `s7`, `http`, `flexible`, `iec104`, `iec104-server`, `dnp3`, `dlms`, `ethernet-ip`, `opc-da`,
  `opc-bridge`, `gps-tracker` now declare their `DriverErrorKind` (`DriverTransient` /
  `DriverConfiguration` / `DriverPermanent` / `DriverUnsupportedOperationException`), so
  `ispf.driver.errors.total{kind}` and driver status stop reporting `unclassified` for them.
  `DriverTypedExceptionsTest` guards the packs against regressions.
- **Error Prone on every `javac`** — `net.ltgt.errorprone` 5.1.1 / `error_prone_core` 2.50.0 across all Java
  modules; ERROR-severity bug patterns fail the compile. Eight patterns promoted from WARNING to ERROR
  after the sweep fixed every occurrence (`DefaultCharset`, `StreamResourceLeak`, `NonAtomicVolatileUpdate`,
  `OrphanedFormatString`, `ArgumentSelectionDefectChecker`, `AlreadyChecked`, `DuplicateBranches`,
  `MissingOverride`); fixes include MQTT publish / Basic-auth / DLMS bytes no longer depending on the JVM
  default charset, unclosed `Files.walk` streams, racy `volatile` counters in test fixtures and dead
  conditions in `PlatformUserService` / `EventCorrelatorService`. `-Pispf.errorprone=false` for local quick
  iteration; see [testing § Static analysis](docs/en/testing.md#static-analysis-error-prone).
- **Nightly dependency vulnerability gate** — `./gradlew cyclonedxBom` produces one CycloneDX SBOM over
  every module's `runtimeClasspath`; the `dependency-vulnerabilities` nightly job scans it with Trivy and
  fails on fixable CRITICAL/HIGH (full report + SBOM as artifact). First run remediated: Tomcat 11.0.26,
  Netty 4.2.18 for the Neo4j driver, Bouncy Castle 1.86, lz4-java 1.11.3, commons-configuration2 2.15.1 —
  all registered in the ADR-0059 pin registry with removal conditions.
- **ObjectManager path-sync benchmark + `synchronized` audit (F-08)** —
  `ObjectManagerPathSyncBenchmarkTest` replays 8 followers × 20 syncs on distinct paths against the
  pre-F-08 instance monitor and the current RW-lock + per-path monitor: **8.2× faster** (402.9 → 49.0 ms
  with a 2 ms simulated DB round-trip); the test asserts ≥ 2× so the split cannot silently regress. All 76
  remaining `synchronized` sites in `ispf-server` reviewed — no other instance-wide monitor on a hot path;
  one watch item (`RecentEventCache` read scans). Report:
  `docs/evidence/quality/2026-09-20-synchronized-audit.md`.
- **Large server services split into focused collaborators** (no API change):
  `ApplicationBundleDeployService` 1459 → 674 lines — tree artifacts loop in
  `BundleTreeArtifactsApplier` (+ `BundleApplyLog`), single-artifact upserts in
  `BundleArtifactDeployers`, operator-UI derivation/persistence in `BundleOperatorUiSync`;
  `WorkflowService` 1329 → 996 — BPMN node execution in `WorkflowTaskExecutor`, instance
  snapshot/event projection in `WorkflowInstanceStatePublisher`, and the five copies of
  the "load waiting instance → engine step → save/publish/fail/notify parent" sequence
  collapsed into `resumeWaitingInstance` / `finishStep`; `ReportService` 1183 → 830 —
  `ReportSqlQuery` (SELECT guard, placeholder binding), `ReportTableExport`
  (CSV/HTML/XLSX/XLS, one workbook writer), `TreeVariablesReportRows`. New unit tests:
  `WorkflowTaskExecutorTest`, `ReportTableExportTest`.
- **Web Console lint gate at zero warnings** — `npm run lint` now runs with
  `--max-warnings 0` (was 180). All `react-hooks/exhaustive-deps`,
  `@typescript-eslint/no-non-null-assertion` and `react-refresh/only-export-components`
  findings are fixed: `!` assertions replaced by `required()` / explicit guards, hook
  dependencies corrected, and non-component exports (context hooks, helpers, catalogs)
  moved to sibling `.ts` modules (`useAdminFocus`, `useAgentChat`, `useDashboardContext`,
  `useTheme`, …) so Fast Refresh keeps component state.
- **Optional Parquet export module** — parquet-mr / Avro / hadoop-common moved from
  `ispf-server` into `packages/ispf-export-parquet` (SPI `HistoryParquetExporter` in
  `ispf-core`, discovered via `ServiceLoader`). Default `bootJar` still includes it;
  `./gradlew bootJar -Pispf.exportParquet=false` builds a slimmer server where
  `GET …/history/export?format=parquet` answers **501** and the cold archive run
  reports `skipped` (ADR-0059 §4).
- **JaCoCo coverage gate** — `./gradlew coverageVerify` (CI pr-fast backend job) fails when a
  module drops below its LINE/BRANCH floor from `coverageFloors` in the root `build.gradle.kts`
  (`ispf-core`, `ispf-expression`, `ispf-plugin-*`, `ispf-server`, `ispf-ai-agent`). Floors sit a
  few points under the 2026-09 baseline and are ratcheted up, never down.
- **Batch function invoke** — `POST /api/v1/objects/by-path/functions/invoke-batch`
  (≤100 items, per-item ACL). Operator alarm bar **Acknowledge all** uses one HTTP call
  instead of N× `acknowledgeAlarm`.
- **Operator tree search** — Web Console object tree search queries the full tree
  (`GET /api/v1/objects/search`), not only already-expanded folders (#204).
- **CEL on event journal feed** — event journal list can filter with CEL expressions (#205).
- **Chart historian granules** — auto chart buckets align with historian rollup granules (#207).
- **OPC UA Sign / SignAndEncrypt** — Milo client/server security policies with PKI trust
  lists; discovery endpoint stays None for GetEndpoints; lab default remains None (#208).
- **Event journal batch purge** — `POST /api/v1/events/journal/purge` deletes stored history
  in one store statement (JDBC / ClickHouse); Cassandra returns 409 (#211).
- **Internal engineering security review (2026-09-09)** — defensive lab surface checks +
  AuthN/AuthZ/ACL/tenant/MFA code review; **not** a hired pen-test and **does not** close G-01.
- **OT Trust Wave 3b** — +7 clean-room codecs: `ocpp`, `odata`, `grpc` (JSON-lab), `openadr`, `scpi`, `visa` (SOCKET-only), `knx-tp`.
- **Enterprise L catalog tooling** (tracked under `tools/historian-scale/`): seed 50k
  history-enabled devices, `GET /api/v1/platform/analytics/history-enabled-count`, and
  analytics-scale gate counting **history-enabled variables** (not binding-rule `/tags`).
- **HMI offline lab soak** — `npm run pwa:offline-field-soak` (Playwright CDP offline, configurable
  duration; demostand **2 h** evidence archived for Post-S33).
- **OT Trust Wave 2 codec promotion** — `redis`, `mitsubishi-slmp`, `yaskawa-memobus`, `sparkplug-b`
  promoted STUB → **PRODUCTION** with real codecs + in-process loopback tests (fake RESP / SLMP 3E /
  Modbus TCP / Moquette+Sparkplug protobuf); matrix `POLL_WRITE`; evidence
  [`docs/evidence/ot-trust/2026-09-05-wave2-codec-promotion.md`](docs/evidence/ot-trust/2026-09-05-wave2-codec-promotion.md).

### Docs

- **Quality hold pack** — G-01 vendor outreach draft, Web Console dogfood checklist, ACL mutate-API audit note. Links from [parked-backlog](docs/en/parked-backlog.md) **P-PENTEST**. Prep ≠ pen-test pass.
- **MQTT wire honesty** — Paho mqttv3 = MQTT **3.1.1**; MQTT 5 documented as a non-goal (#209).
- **Nested dashboard inheritContext** — nested dashboards honor inheritContext (#206).
- **External AI IDE / hosted SPA** — how-to for Cursor/VS Code: MCP, BFF invoke, Vite `base`, ui-pack zip. Hub [`docs/en/external-ide.md`](docs/en/external-ide.md) (RU [`docs/ru/external-ide.md`](docs/ru/external-ide.md)); P7/P9, agent-knowledge approach **I**, marketplace, solution-developer-guide.
- **OT Trust BL-140 lab soak pull 2026-09-10…14** — P1/P2/P3 timer JSON all `pass: true` / RUNNING via jump+`ispf_lab_ed25519`; supersedes Cloud Agent SSH blocker for [#212](https://github.com/iot-solutions-ru/ispf/pull/212). Lab ≠ field / not OT 10/10. Evidence [`docs/evidence/ot-trust/2026-09-14-bl140-lab-soak-pull.md`](docs/evidence/ot-trust/2026-09-14-bl140-lab-soak-pull.md).
- **OT Trust BL-140 lab soak stopped** — operator stop 2026-09-14; P-OT marked Consumed (lab); timers cleaned. Not field Done / not OT 10/10. Evidence [`docs/evidence/ot-trust/2026-09-14-bl140-lab-soak-stopped.md`](docs/evidence/ot-trust/2026-09-14-bl140-lab-soak-stopped.md).
- **OT Trust BL-140 Pilot #1 soak day 2** — auto soak-check 2026-09-07 06:00 MSK pass (`RUNNING`, 50 tags). Evidence [`docs/evidence/ot-trust/2026-09-07-bl140-pilot1-day2.md`](docs/evidence/ot-trust/2026-09-07-bl140-pilot1-day2.md).
- **OT Trust BL-140 Pilot #1 C5 + daily soak check** — disconnect/reconnect on `lab-ot-vlan-192.168.100` (`ERROR`/`Not connected` → `RUNNING`); `tools/ot-trust/pilot1-modbus-soak-check.py` + lab systemd timer 06:00 MSK. Not field Done / not OT 10/10. Evidence [`docs/evidence/ot-trust/2026-09-06-bl140-pilot1-c5-disconnect.md`](docs/evidence/ot-trust/2026-09-06-bl140-pilot1-c5-disconnect.md).
- **OT Trust BL-140 Pilot #1 lab day 1** — named site `lab-ot-vlan-192.168.100`; Modbus peer `:1502`; ISPF device 50 tags RUNNING; write+historian §1 green; soak journal day 1. Not field Done / not OT 10/10. Evidence [`docs/evidence/ot-trust/2026-09-06-bl140-pilot1-lab-day1.md`](docs/evidence/ot-trust/2026-09-06-bl140-pilot1-lab-day1.md).
- **OT Trust BL-140 Pilot #1 kickoff** — Modbus plant field-prep pack: C1–C6 checklist + site intake, empty soak journal instance, playbook links. Evidence [`docs/evidence/ot-trust/2026-09-06-bl140-pilot1-kickoff.md`](docs/evidence/ot-trust/2026-09-06-bl140-pilot1-kickoff.md).
- **OT Trust BL-141 GPS tracker fixture** — NMEA TCP listener stand-in + feed→`/last` smoke (compose peers **14/20**). Evidence [`docs/evidence/ot-trust/2026-09-06-bl141-gps-tracker-fixture.md`](docs/evidence/ot-trust/2026-09-06-bl141-gps-tracker-fixture.md).
- **OT Trust BL-141 Modbus RTU fixture** — RTU ADU (unit+PDU+CRC16) over TCP lab bridge + FC6/FC16→FC3 smoke (compose peers **13/20**). Evidence [`docs/evidence/ot-trust/2026-09-06-bl141-modbus-rtu-fixture.md`](docs/evidence/ot-trust/2026-09-06-bl141-modbus-rtu-fixture.md).
- **OT Trust BL-141 S7 SoftPlc fixture** — `fbarresi/softplc` ISO-on-TCP `:102` + REST seed/verify DB1 REAL @80 (compose peers **12/20**). Evidence [`docs/evidence/ot-trust/2026-09-06-bl141-s7-fixture.md`](docs/evidence/ot-trust/2026-09-06-bl141-s7-fixture.md).
- **OT Trust BL-141 DNP3 fixture** — stdlib TCP outstation + integrity-poll smoke (compose peers **11/20**, poll-only ADR-0057). Evidence [`docs/evidence/ot-trust/2026-09-06-bl141-dnp3-fixture.md`](docs/evidence/ot-trust/2026-09-06-bl141-dnp3-fixture.md).
- **OT Trust BL-141 Modbus UDP fixture** — stdlib MBAP-over-UDP peer + FC6/FC16→FC3 smoke (compose peers **10/20**). Evidence [`docs/evidence/ot-trust/2026-09-06-bl141-modbus-udp-fixture.md`](docs/evidence/ot-trust/2026-09-06-bl141-modbus-udp-fixture.md).
- **OT Trust BL-141 DLMS fixture** — stdlib TCP WRAPPER peer + SET/GET REGISTER smoke (compose peers **9/20**). Evidence [`docs/evidence/ot-trust/2026-09-06-bl141-dlms-fixture.md`](docs/evidence/ot-trust/2026-09-06-bl141-dlms-fixture.md).
- **OT Trust BL-141 EtherNet/IP fixture** — stdlib CIP UCMM peer + Write/Read Tag DINT smoke (compose peers **8/20**). Evidence [`docs/evidence/ot-trust/2026-09-06-bl141-ethernet-ip-fixture.md`](docs/evidence/ot-trust/2026-09-06-bl141-ethernet-ip-fixture.md).
- **OT Trust BL-141 IEC 104 fixture** — stdlib IEC 60870-5-104 TCP outstation + C_SE_NC_1/C_RD_NA_1 smoke (compose peers **7/20**). Evidence [`docs/evidence/ot-trust/2026-09-06-bl141-iec104-fixture.md`](docs/evidence/ot-trust/2026-09-06-bl141-iec104-fixture.md).
- **OT Trust BL-141 BACnet fixture** — stdlib BACnet/IP UDP lab agent + Read/WriteProperty smoke (compose peers **6/20**). Evidence [`docs/evidence/ot-trust/2026-09-06-bl141-bacnet-fixture.md`](docs/evidence/ot-trust/2026-09-06-bl141-bacnet-fixture.md).
- **OT Trust BL-141 fixture depth** — SNMP + HTTP lab docker fixtures + smoke (compose peers **5/20**); stdlib agents; self-tests without docker. Evidence [`docs/evidence/ot-trust/2026-09-06-bl141-snmp-http-fixtures.md`](docs/evidence/ot-trust/2026-09-06-bl141-snmp-http-fixtures.md).
- **OT Trust post-merge honesty** — after Waves 1–11 / catalog **162/162** (#144): lab ≠ field certification; TOP-20 docker fixture/smoke inventory (3/20 compose peers); next depth = BL-141 fixtures + plant soaks, not more stubs. Evidence [`docs/evidence/ot-trust/2026-09-06-post-merge-lab-vs-field.md`](docs/evidence/ot-trust/2026-09-06-post-merge-lab-vs-field.md).
- **OT Trust Wave 3 — 13 clean-room codec promotions** — `beckhoff-ads`, `mitsubishi-melsec`, `iec62056`, `ieee2030-5`, `mqtt-sn`, `nats`, `pulsar` (lab framing), `onvif`, `mtconnect`, `knx`, `lwm2m`, `websocket`, `graphql` → PRODUCTION with loopback tests; Apache-2.0 / JDK-only; high-risk stacks untouched; evidence `docs/evidence/ot-trust/2026-09-05-wave3-codec-promotion.md`.
- **OT Trust — raise readiness for all 162 packs** — stub-kit **v0.2** (lab loopback write) +
  contract tests for catalog stubs → audit label **`STUB_LAB`** (honest: still no protocol codec);
  `tools/driver-stubs/raise-stub-readiness.py`; WRITE_UNDERCLAIM false-positives for ingress read-only drivers fixed.
- **OT Trust — full 162-driver readiness audit** — `tools/driver-readiness-audit.py` + report
  [`docs/evidence/ot-trust/driver-readiness.md`](docs/evidence/ot-trust/driver-readiness.md)
  (matrix honesty: promote `email`/`sms`/`webhook`/`smb`, claim `smpp` WRITE; CI gate on interop workflow).
- **OT Trust Wave 1 hardening** — writable Modbus lab fixture (`deploy/driver-interop/modbus/server.py`) replaces `oitc/modbus-server` (FC6 reset in CI); smoke covers FC6+FC16 + optional OPC UA write; writePoint↔capability source gate; lab day-1 journal.
- **OT Trust Wave 1 kickoff** — unpark P-OT; [ADR-0057](docs/en/decisions/0057-ot-trust-wave1-dnp3-poll-only.md) (DNP3 PRODUCTION poll-only); `http` WRITE in production matrix; evidence `docs/evidence/ot-trust/`.
- **G-01 pen-test prep (deeper+)** — RoE [pen-test-roe.md](docs/en/pen-test-roe.md), vendor questionnaire, expanded case catalog (+ audit/export), case-results/evidence-index templates, preflight with OpenAPI status + security-header capture; operator [pen-test-prep.md](docs/en/pen-test-prep.md).
- **G-01 pen-test SOW** — [pen-test-scope.md](docs/en/pen-test-scope.md); evidence folder `docs/evidence/security-pentest/`.
- **ADR-0056** — WebAuthn / IdP OTP MFA follow-up (BL-194) **Proposed** (implementation still parked).
- **Parked backlog board** — [docs/en/parked-backlog.md](docs/en/parked-backlog.md) (OT Trust Wave 1 **in progress**; live ERP / WebAuthn / pen-test / field tablet stay parked; Enterprise L lab PASS noted).
- **Enterprise L lab evidence** (2026-09-05, `192.168.100.10`): 50k history-enabled + ≥1B CH rows + multi-tag p95≈49 ms — `docs/evidence/historian-scale/`.
- Enterprise L playbook paths restored to `tools/historian-scale/` (seed/count/gates).
- Historian JVM scale gate archive (`docs/evidence/historian-scale/`).
- HMI offline 2h lab journal + JSON under `docs/evidence/hmi-offline/`.

## [0.9.207] - 2026-09-01

### Fixed

- **SQL statement splitting** — migration and seed scripts split on `;` within single-line
  batches (respects quoted literals); fixes H2 CI failures on multi-statement bundle SQL.
- **Example bundle H2 compatibility** — `lab-mqtt-temperature` and `mini-tec` migrations use
  `DOUBLE` / `TIMESTAMP` instead of Postgres-only types.
- **Bundle deploy suite** — import step requires strict `OK` status again (no PARTIAL soft-pass).

### Docs

- Scorecard demostand pin **0.9.207**.

## [0.9.206] - 2026-09-01

### Fixed

- **Migration applyPending scope** — bundle deploy applies pending migrations for the
  target data source only (fixes cross-app pollution when versions collide on H2 CI).
- **Compensating cleanup (H1-full)** — failed/partial deploys that do not activate a
  snapshot best-effort remove manifest tree paths (first install) or bundle visual
  groups only (when a prior active snapshot exists).

### Docs

- Scorecard demostand pin **0.9.206**.

## [0.9.205] - 2026-09-01

### Fixed

- **Bundle deploy honesty (H1-lite)** — deploy status is `OK` / `PARTIAL` / `FAILED`
  (no silent force-`OK`); marketplace install and AI `deploy_step_import` preserve
  that status; failed/partial imports do not mark the playbook step complete.
- **Active snapshot only on clean deploy** — `recordDeployment` runs after
  `syncApplicationTree`; PARTIAL/FAILED attempts are audited with
  `is_active=false` and do not clear the previous `findActive()` row.

### Docs

- Scorecard demostand pin **0.9.205**.

## [0.9.204] - 2026-08-31

### Fixed

- **Periodic binding consecutive failures** — after N RuntimeExceptions (default 5,
  `ispf.binding.periodic.max-consecutive-failures`) delete schedule row, skip in-JVM,
  and persist `enabled=false` on `@bindingRules` when possible.

### Docs

- HMI live FPS re-smoke on demostand **0.9.203**: `ui-pump-station` median 60 FPS,
  517 Object WS `VARIABLE_UPDATED` (`docs/evidence/hmi-fps/`).

## [0.9.203] - 2026-08-31

### Fixed

- **Workflow trigger index prune** — stale workflow paths removed from
  `WorkflowEventTriggerIndex` after ObjectNotFound soft-fail (C2 follow-on).
- **SQL binding orphan auto-disable** — missing target disables tree/app SQL
  bindings once (H4 parity with alert orphan disable-once).

### Docs

- Scorecard demostand pin **0.9.202**; CEL verify + AI HVAC/MES/SCADA soft re-soak
  evidence archived for 0.9.202.

## [0.9.202] - 2026-08-31

### Fixed

- **Analytics scheduler retry loop (C1)** — failed due-tag evaluation now `markRan`
  with error instead of staying perpetually due.
- **Workflow trigger soft-fail (C2)** — stale trigger index entries no longer abort
  sibling variable/event workflow fan-out.
- **Periodic binding schedule advance (H3)** — `RuntimeException` no longer advances
  `next_run_at` (matches ObjectNotFound orphan path).
- **Orphan alert disable-once (H4)** — in-memory guard stops 1 Hz WARN spam when
  disable succeeds or fails after first missing-target hit.
- **Process program ObjectNotFound (H7)** — missing target logs WARN + records cycle.
- **Analytics quality propagation (H6)** — per-tag soft-fail on missing objects.
- **Boot startup order (H8)** — driver auto-start and index rebuilds run after
  `PlatformObjectReadinessGate.markObjectTreeReady` (safe order constants).
- **Metrics probe / derived-tag idle gates** — no tree writes before initialized.

### Changed

- **Corrupt roles JSON (H2)** — `deserializeRoles` paths log WARN (behavior unchanged).
- **Agent session turns (H5)** — `@Transactional` on `AgentSessionRepository.saveTurn`.
- **Platform scheduler failures** — tree/legacy schedule action errors now log WARN.

## [0.9.201] - 2026-08-30

### Fixed

- **Scheduler idle gates** — platform schedules, process programs, workflow retry,
  and workflow cron wait for `ObjectManager.isInitialized()` before work.
- **Orphan alert auto-disable** — missing watch target / ALERT node disables the
  rule once instead of WARN-spamming every poll tick.

### Changed

- **Platform metrics** — `objectTree.ready` in `/api/v1/platform/metrics` snapshot;
  docs list Prometheus `ispf.object_tree.ready`.

## [0.9.200] - 2026-08-30

### Fixed

- **Self-diagnostics bootstrap** — probe variable zero values no longer use a
  Java ternary that promotes `0` to `Double` (INTEGER DataRecord rejected;
  demostand skipped seeding `platform-metrics-probe` vars + dashboard).

## [0.9.199] - 2026-08-30

### Fixed

- **Alert rule soft-fail / idle gate** — missing watch target or ALERT node no longer
  aborts the periodic poll / variable-change fan-out; scheduler waits for
  `ObjectManager.isInitialized()`.
- **Periodic binding fireDue soft-fail** — `ObjectNotFound` removes the stale
  `platform_binding_periodic_rules` row instead of stopping the tick.

### Added

- **Prometheus** — `ispf.object_tree.ready` gauge (0/1 from `ObjectManager.isInitialized()`).

## [0.9.198] - 2026-08-30

### Fixed

- **Analytics tag catalog boot race** — do not scan `@bindingRules` until
  `ObjectManager` is initialized (stops early WARN ObjectNotFound spam).

## [0.9.197] - 2026-08-30

### Fixed

- **Historian / periodic binding discovery** — `@bindingRules` path scan joins
  `object_nodes` so orphan variables for deleted objects no longer WARN.
- **SQL binding delete cascade** — deleting a tree object disables matching
  application + tree SQL bindings targeting that subtree.
- **AI agent UTF-8 mojibake** — operator-visible Russian/punctuation literals
  restored in agent services.
- **Prometheus** — `ispf.websocket.clients` gauge for open Object WS sessions.

## [0.9.196] - 2026-08-30

### Fixed

- **Report tree-variables MEMBER ACL** — interactive report/export/agent runs omit
  per-variable ACL-denied rows (`VariableMemberAccessService`); report API paths
  require object read/write. CEL demostand verify smoke archived for 0.9.195.

## [0.9.195] - 2026-08-30

### Fixed

- **Scheduler idle gate** — periodic binding / application SQL binding / analytics
  schedulers skip work until `ObjectManager` is initialized (avoids early-boot
  `ObjectNotFoundException` ERROR spam before the object tree is ready).
- **SQL binding soft-fail** — missing target object or variable on refresh logs a
  warning and skips the binding instead of failing the scheduler tick
  (`SqlBindingObjectService`, `ApplicationSqlBindingService`).
- **Legacy user object path** — `PlatformUserObjectTreeService.syncUser` migrates
  exact `root.users.<username>` to `root.platform.security.users.<username>`
  before ensuring the tree node (fixes `dogfood-deploy` sync ERROR).

## [0.9.194] - 2026-08-30

### Fixed

- **WebSocket `/ws/objects` handshake** — local profile `issuer-uri` placeholder
  (`example.invalid`) made lazy `JwtDecoder` resolution throw
  `IllegalStateException` / `UnknownHostException` outside the `JwtException`
  catch, flooding demostand logs with `HandshakeFailureException`. Opaque
  platform tokens skip JWT decode; decoder resolution failures return false
  instead of failing the handshake hard.

### Documentation / prior Unreleased

- **CI nightly Invalid workflow** — `run` + `uses` were merged on the BL-180
  upload step (since 2026-08-24), so GitHub rejected the file (0-job failures;
  schedules stalled). Split the step; workflow file is `nightly.yml` with
  `push-ack` and heavy jobs gated `if: event != push`.
- **HMI live FPS gate** — unmocked demostand path opens a real operator mimic
  (`E2E_OPERATOR_APP`, default `ui-pump-station`), requires Object WS
  `VARIABLE_UPDATED`, writes optional evidence JSON (`E2E_LIVE_FPS_EVIDENCE`).
- Demostand **0.9.193** `ui-pump-station` live FPS: median **60**, 479 WS updates
  (`docs/evidence/hmi-fps/2026-08-30-ispf-vps-0.9.193-ui-pump-station.json`).

## [0.9.193] - 2026-08-30

### Fixed / Changed

- **License PEM** — shared `LicensePublicKeySupport.parsePrivateKey` for bundle + analytics-pack signing (literal `\n` / single-line forms); round-trip unit test.

### Documentation

- Post-S33 scorecard / tender honesty (pin **0.9.192**, AI re-soak **0.9.191**, G-03 RLS, ADR-0055 expression-language + verify smoke).
- Security tenancy/RLS + G-08; HMI offline CI baseline reaffirm.

### Changed

- Platform version bump to **0.9.193**.

## [0.9.192] - 2026-08-30

### Fixed

- **License PEM env loading** — signing/verify tolerate literal `\n` sequences
  left by systemd `EnvironmentFile` / dotenv (was `Illegal base64 character 5c`
  on AI live `apply:true`). Demostand enable script writes single-line PEMs.

### Evidence

- BL-180 soft re-soak on demostand **0.9.191**: HVAC/MES/SCADA
  `functionalOk` + `softBudgetMet` (~19s each), `bundleTrust=signed`
  (`docs/evidence/ai-generator/2026-08-30-ispf-vps-0.9.191-*`).

### Changed

- Platform version bump to **0.9.192**.

## [0.9.191] - 2026-08-30

### Fixed

- **BL-154 Object Query / function / binding residual** — interactive HTTP and
  agent function invocation plus binding evaluation run in `MEMBER` mode; OQ
  live/historian projections, variable introspection, expands, platform ref, and
  application-script reads omit variables denied by `readRoles`; platform ref
  writes reject denied updates. Background scheduler / binding-engine automation
  remains `SYSTEM`.
- Platform backup remains **admin-only** (regression test + docs honesty).

### Changed

- Platform version bump to **0.9.191**; AI context pack refresh.
- CI nightly no longer runs on every `main` push (schedule + `workflow_dispatch`
  only) to restore usable gate signal.

## [0.9.190] - 2026-08-30

### Fixed

- **BL-154 trusted-channel close** — per-variable ACL (`MEMBER` via
  `VariableMemberAccessService`) on analytics query/export/expression, agent
  history/analytics tools, WebSocket delivery, object editor, expression
  evaluate, and Haystack/Brick semantic export/query.
- **Federation tunnel on-behalf-of** — edge installs delegated principal;
  anonymous value/history/invoke denied (health probes stay channel-only).
- **Federation HTTP peer on-behalf-of (G-05)** — hub sends
  `X-ISPF-On-Behalf-Of-User` / `Roles` / `Tenant`; peer
  `FederationOnBehalfOfFilter` applies channel ∩ claimed roles (no privilege
  escalation) before `MEMBER` enforcement.
- **Hub federated proxy fail-closed** — omit remote-only variables without local
  ACL metadata; non-admin proxy write requires local variable definition.

### Changed

- Platform version bump to **0.9.190**; AI context pack refresh for the release.
- Security / federation / compliance docs and scorecard post-audit note updated
  (frozen 0.9.102 Security score unchanged until next full audit).

## [0.9.189] - 2026-08-30

### Added

- **CEL formal verification (product gate, ADR-0055)** — Z3-backed checks for boolean
  conditions (unsatisfiable / tautology), equivalence proofs, runtime settings
  (`ispf.expression.formal-verification.*`), REST
  `POST /api/v1/expressions/verify` and `/verify-equivalence`, AI tool
  `verify_cel_condition`, and enforcement on alert/binding apply (human REST + AI).
- **Workflow BPMN design-time formal gate** — sequence-flow conditions verified on
  `saveBpmn` and on activate (`ACTIVE`).
- **Historian helper formal rewrite** — `avg`/`min`/`max`/`last`/`sum`/`live` calls
  map to correlated `self.__histN` placeholders for SMT (template-level, not sample
  expansion).
- **97 protocol catalog stub drivers** as individual `ispf-driver-<id>` packs
  (Apache-2.0, `STUB` maturity, shared `ispf-driver-stub-kit`), bringing the
  documented pack catalog to **162** entries ([drivers](docs/en/drivers.md)).
- Root **Keep a Changelog** (`CHANGELOG.md`) + Russian summary (`docs/ru/changelog.md`).

### Changed

- **CEL** `dev.cel:cel` **0.13.1 → 0.14.0** (formal verifier available; Program Planner path).
- **protobuf-java** aligned to **4.36.0** (root force + Spring Boot BOM override) so
  CEL 0.14 gencode and runtime stay compatible.
- Dependabot upgrades on `main`: Spring Boot **4.1.1**, Gradle Wrapper **9.7.1**,
  Jackson, Avro, SMBJ, JSch, Docker Buildx action, and web-console npm bumps
  (antd, framer-motion, testing-library, …).
- **`@vitejs/plugin-react` → 6.1.0** with `apps/web-console/.npmrc`
  `legacy-peer-deps=true` (Babel peer conflict with Vite 8 / Rolldown).
- AI **context pack** generator parses the full Complete/`Полный каталог` driver table
  (maturity + license columns).
- Platform version bump to **0.9.189**.

### Fixed

- Flyway **V89** `random_uuid` DDL skipped on H2 via existing `${rls_block_*}` placeholders
  (PostgreSQL-only body), unblocking Spring tests after CEL/protobuf work.
- Context pack regeneration no longer collapses to the maturity summary table (~23 rows).

## [0.9.188] - 2026-08-25

### Added

- VPS helper and evidence for **signed bundles** gate
  (`deploy/tools/vps-enable-signed-bundles.sh`, evidence journals).
- Post-S33 / MES GA smoke evidence on VPS; PostgreSQL `random_uuid` compat migration (V89).

### Fixed

- Bundle license verification of `contentSha256` against **raw JSON** (signed-bundles path).

### Changed

- Platform version bump to **0.9.188**; AI context pack refresh for the release.

[Unreleased]: https://github.com/iot-solutions-ru/ispf/compare/v1.0.0...HEAD
[1.0.0]: https://github.com/iot-solutions-ru/ispf/compare/v0.9.208...v1.0.0
[0.9.193]: https://github.com/iot-solutions-ru/ispf/compare/v0.9.192...v0.9.193
[0.9.192]: https://github.com/iot-solutions-ru/ispf/compare/v0.9.191...v0.9.192
[0.9.191]: https://github.com/iot-solutions-ru/ispf/compare/v0.9.190...v0.9.191
[0.9.190]: https://github.com/iot-solutions-ru/ispf/compare/v0.9.189...v0.9.190
[0.9.189]: https://github.com/iot-solutions-ru/ispf/compare/v0.9.188...v0.9.189
[0.9.188]: https://github.com/iot-solutions-ru/ispf/releases/tag/v0.9.188
