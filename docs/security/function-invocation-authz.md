# Function Invocation & Automation Authorization Audit

## 1. Security Model & Core Invariant

ISPF enforces an **explicit-elevation, author-scoped execution model** ("owner's model") for functions and user-authored automations:

1. **Everything user-editable runs strictly with its author's / caller's rights.**
   - Direct function invocations, nested function calls (`invoke_function` / `invoke` / `@/fn/...`), expression bindings, schedules, workflows, event correlators, and process programs do **not** gain elevated privileges merely by nesting, running on a scheduler thread, or targeting a system variable.
   - `FunctionInvocationScope.isNested()` never bypasses `INVOKE` ACLs, `invokeRoles`, or `executeQuery` access controls.
2. **Privilege elevation (`runAs`) comes exclusively from functions the user cannot edit.**
   - `FunctionDescriptor` and deployed `application_functions` carry an explicit `owner` (creating/last-authoring principal) and an admin-only `runAs` boolean flag (`false` by default).
   - Only a global `admin` can set `runAs = true`, retain `runAs = true`, or modify a `runAs = true` function (or deploy/redeploy/roll back a bundle or blueprint containing `runAs = true` functions).
   - On any save by a non-admin (`developer`, `tenant-admin`, `operator`), editing a `runAs = true` function—or any function whose existing `invokeRoles` or `INVOKE` ACL the editor cannot themselves satisfy—is **rejected**, preventing privilege escalation and "backdoor then lose `WRITE`" attacks. Non-admins cannot set or preserve `runAs = true`.
3. **Tenancy is a non-bypassable outer boundary.**
   - Even when invoking a `runAs = true` function, execution remains strictly confined to the caller's/object's tenant scope (`ObjectTreeTenantContext` / `TenantScopeService`). Tenant callers can never elevate across tenants or into global platform resources (`root.platform.security`, `root.platform.tenants`, local JDBC catalogs).
4. **Platform `systemTrusted` is reserved strictly for internal platform code.**
   - Genuine platform-internal operations (bootstrap/reconciliation, SQL binding sync, internal health/metrics) may use `systemTrusted`. User-authored schedules, workflows, binding rules, correlators, and process programs must **never** run `systemTrusted`.

---

## 2. Complete Audited Inventory

### 2.1 Function Execution & Nested Call Paths

| Area | Exact Location | Vulnerability / Gap Found |
|------|----------------|---------------------------|
| `FunctionInvocationScope` | `packages/ispf-server-spi/src/main/java/com/ispf/server/function/FunctionInvocationScope.java:9-65` | Tracks only `NESTED_DEPTH` and `SYSTEM_TRUSTED_DEPTH` thread-locals. Carries no caller `Authentication`, no distinction between explicit `runAs` function elevation and `systemTrusted`, and no `runAs` owner identity. |
| `FunctionInvokeAccessService` | `packages/ispf-server/src/main/java/com/ispf/server/function/FunctionInvokeAccessService.java:38-85` | `guardScriptOnlyFunction` (lines 56–70) unconditionally allows `executeQuery` whenever `FunctionInvocationScope.isNested() || FunctionInvocationScope.isSystemTrusted()`. Any user who can author or invoke an outer script function calling `executeQuery` bypasses the privilege check. |
| `FunctionService.invoke` | `packages/ispf-server/src/main/java/com/ispf/server/function/FunctionService.java:59-120` | Calls `guardScriptOnlyFunction(objectPath, functionName, null)` only. Performs **no** object `INVOKE` ACL check, **no** `invokeRoles` check, **no** `runAs` evaluation, and **no** `VariableAclRequestContext` switching for internal/nested/background callers. |
| `ScriptFunctionHandler` | `packages/ispf-server/src/main/java/com/ispf/server/function/ScriptFunctionHandler.java:105-153` | `nestedContext` passes hardcoded `depth = 0` on every `invokeInternal` call (defeating `MAX_CALL_DEPTH`) and wraps nested calls in `FunctionInvocationScope.callNested(...)` -> `functionService.invoke(...)`, granting nested bypasses without preserving or limiting caller authority. |
| `ApplicationFunctionRuntime` | `packages/ispf-server/src/main/java/com/ispf/server/application/function/ApplicationFunctionRuntime.java:82-139` | `ScriptExecutionContext.invokeFunction` (lines 107–117) calls `store.findLatest` and recurses directly into `invokeInternal`, **completely bypassing** `FunctionService` and `FunctionInvokeAccessService` (`INVOKE` ACL, `invokeRoles`, `executeQuery` guard, and `runAs`). |
| `ServerBindingEvaluationContext` & `PlatformRefExecutor` | `packages/ispf-server/src/main/java/com/ispf/server/object/ServerBindingEvaluationContext.java:56-88`; `packages/ispf-server/src/main/java/com/ispf/server/ref/PlatformRefExecutor.java:41-135` | `call(...)` / `fire(...)` do not enforce `INVOKE` / `invokeRoles` checks on target functions or events when invoked from expressions, bindings, or process programs; variable `read` / `write` only enforce member ACLs when `VariableAclRequestContext` is bound (`MEMBER`). |
| `PulseVariableFunctionHandler` & `PlatformScriptBridge` | `packages/ispf-server/src/main/java/com/ispf/server/function/PulseVariableFunctionHandler.java:50-65`; `packages/ispf-server/src/main/java/com/ispf/server/application/script/PlatformScriptBridge.java:178-224` | `PulseVariableFunctionHandler.invoke`, `PlatformScriptBridge.writeVariableFields`, `setDriverTelemetry`, and `instantiateModelIfMissing` mutate variables/models directly on `ObjectManager` / `BlueprintApplicationService` without enforcing member variable/object ACLs under the active principal. |
| `FederationTunnelLocalProxyService` | `packages/ispf-server/src/main/java/com/ispf/server/federation/FederationTunnelLocalProxyService.java:165-184` | Calls `requireDirectInvoke`, then invokes `functionService.invoke(...)` without binding `VariableAclRequestContext.callAsMember` or principal context. |

### 2.2 Function Metadata, Authoring, Edit, Save Validation & Bundle Deploy Paths

| Area | Exact Location | Vulnerability / Gap Found |
|------|----------------|---------------------------|
| `FunctionDescriptor` | `packages/ispf-core/src/main/java/com/ispf/core/object/FunctionDescriptor.java:12-22` | Lacks `owner` (creating/authoring principal) and `runAs` (admin-only elevation flag) fields. Same gap in `DeployedFunction`, `ApplicationFunctionStore` (`application_functions` table), `BundleFunction`, `FunctionDescriptorDto`, and `schema/bundle.schema.json`. |
| Object-`WRITE` gating & empty ACL fail-open | `packages/ispf-server/src/main/java/com/ispf/server/api/ObjectBehaviorController.java:39-73`; `packages/ispf-server/src/main/java/com/ispf/server/api/support/ObjectWriteGuard.java:42-47`; `packages/ispf-server/src/main/java/com/ispf/server/security/acl/ObjectAccessService.java:24-27, 219-223, 282-292`; `packages/ispf-ai-agent/src/main/java/com/ispf/server/ai/agent/AgentFunctionTools.java:91-120` | Function saves check only `WRITE` on the parent object. Because empty ACLs fail open everywhere except `root.platform.security` and `root.platform.tenants`, any `developer` with `WRITE` (or on an object with an empty ACL) can overwrite or delete an admin-protected function. |
| `ObjectVariableService.upsertFunction` / `deleteFunction` | `packages/ispf-server/src/main/java/com/ispf/server/object/ObjectVariableService.java:458-577, 625-639` | Receives no caller `Authentication`, does not check whether the editor can invoke the existing function (`invokeRoles` / `INVOKE` ACL), does not protect `runAs` functions, and allows non-admins to retain/set `runAs` or rewrite admin-only scripts before losing `WRITE`. |
| `FunctionScriptValidator.validateResolvedStep` | `packages/ispf-server/src/main/java/com/ispf/server/application/script/FunctionScriptValidator.java:219-231` | Switch over normalized step types has an empty `default -> {}` branch: `invoke_function` (and normalized `invoke`) step targets are not validated at save time, including checking whether the author is permitted to invoke static nested targets. |
| Deployed app functions shadowing tree functions & `ROLES_CONFIG` bundle deploy | `packages/ispf-server/src/main/java/com/ispf/server/function/ScriptFunctionHandler.java:70-81`; `packages/ispf-server/src/main/java/com/ispf/server/config/IspfRoles.java:56-58`; `packages/ispf-server/src/main/java/com/ispf/server/application/api/ApplicationController.java:173-225, 300-330, 410-423, 522-578`; `ApplicationBundleDeployService`; `BundleArtifactDeployers:156-258`; `PackageController`; `SolutionCatalogController`; `BlueprintController`; `BlueprintEngine:772-798`; `AgentApplicationTools`; `AgentTreeTools`; `AgentDeployPlaybookTools` | `ScriptFunctionHandler.supports` yields whenever `applicationFunctionStore.findLatest(...)` exists, letting deployed app functions shadow tree functions. `ROLES_CONFIG` / `isConfigurator` allows `developer` to deploy/redeploy/roll back bundles, single functions, packages, and blueprints without admin checks for `runAs` functions or existing un-invocable/`runAs` targets. |

### 2.3 User-Authored Async, Scheduled & Reactive Paths

| Area | Exact Location | Vulnerability / Gap Found |
|------|----------------|---------------------------|
| Schedules | `packages/ispf-server/src/main/java/com/ispf/server/application/api/PlatformScheduleController.java:28-38`; `packages/ispf-server/src/main/java/com/ispf/server/api/ScheduleObjectController.java:24-59`; `packages/ispf-server/src/main/java/com/ispf/server/application/schedule/PlatformSchedulerService.java:79-117, 146-266`; `packages/ispf-server/src/main/java/com/ispf/server/schedule/ScheduleObjectService.java` | `ROLES_CONFIG` (`developer`) can create/update schedules (and `ScheduleObjectController` skips `TenantScopeService`/`ObjectAccessService` checks). Tree schedules have no `owner` and unconditionally run `systemTrusted = true` (`PlatformSchedulerService:225-228`); legacy `platform_schedules` run `systemTrusted = true` whenever `owner == null` (`PlatformSchedulerService:190`), wrapping execution in `FunctionInvocationScope.runSystemTrusted` (`260-264`). |
| Binding rules & MQTT ingress | `packages/ispf-server/src/main/java/com/ispf/server/config/IspfAuthorizationRules.java:211-215`; `packages/ispf-server/src/main/java/com/ispf/server/api/BindingRulesController.java:68-118`; `packages/ispf-core/src/main/java/com/ispf/core/binding/BindingRule.java:11-27`; `BindingRulesService`; `BindingRuleEngine:305-615`; `BindingPeriodicScheduler`; `MqttGatewayIngressDispatchService:234-250` | `PUT/DELETE /api/v1/objects/by-path/binding-rules` is open to `ROLES_READ` (`operator`!). `BindingRulesController` omits `tenantVirtualRootService.toCanonical` and `tenantScopeService.requirePathInScope`. `BindingRule` stores no `author`/`owner`, and periodic/reactive evaluations run expressions, `call(...)`, `fire(...)`, and variable writes without an author principal. |
| Workflows | `packages/ispf-server/src/main/java/com/ispf/server/api/WorkflowController.java:39-133`; `packages/ispf-server-workflow/src/main/java/com/ispf/server/workflow/WorkflowService.java`; `packages/ispf-server-workflow/src/main/java/com/ispf/server/workflow/WorkflowTaskExecutor.java:80-97, 292-307`; `WorkflowEventTriggerListener`; `WorkflowCronTriggerService`; `WorkflowRetryScheduler`; `WorkflowDueTimerScheduler`; `WorkflowWebhookController` | `WorkflowController` endpoints lack explicit `ObjectAccessService` & `TenantScopeService` checks; `WorkflowService` does not store workflow `owner`; `WorkflowTaskExecutor` unconditionally runs `executeUserTaskAction` and `invokeWorkflowFunction` (`INVOKE_FUNCTION`) in `FunctionInvocationScope.runSystemTrusted` / `callSystemTrusted`; event/cron/webhook/retry triggers execute without binding an author principal. |
| Event correlators | `EventCorrelatorController`; `packages/ispf-server/src/main/java/com/ispf/server/correlator/EventCorrelator.java`; `AutomationCorrelatorCatalog`; `packages/ispf-server/src/main/java/com/ispf/server/correlator/EventCorrelatorService.java:598-660` | Correlators store no `owner` and execute `RUN_WORKFLOW`, `FIRE_EVENT`, and `SET_VARIABLE` without an author principal. |
| Process programs | `packages/ispf-server/src/main/java/com/ispf/server/process/ProcessProgramObjectService.java`; `packages/ispf-server/src/main/java/com/ispf/server/process/ProcessProgramRunner.java:99-166` | `PROCESS_PROGRAM` objects store no `owner`; cyclic `@Scheduled` evaluation and `writeOutput` (`objectManager.setVariableValue`) run without an author principal or ACL check. |
| Direct variable tampering on automation objects | `packages/ispf-server/src/main/java/com/ispf/server/api/ObjectVariableController.java:200-273`; `ObjectVariableService.patchVariable` | Allows writing executable variables (`bpmnXml`, `actionJson`, `controlExpression`, etc.) or attempting to write a stored `owner` variable directly unless guarded and re-authored to the modifying principal. |

---

## 3. Target Authorization & `runAs` Architecture

### 3.1 `FunctionDescriptor`, `DeployedFunction` & Database Schema

- **`FunctionDescriptor`** gains `owner` (`String`, nullable for legacy/bootstrap) and `runAs` (`boolean`, default `false`).
- **`DeployedFunction`** and `application_functions` (`Flyway V104`) gain `owner VARCHAR(255)` and `run_as BOOLEAN NOT NULL DEFAULT FALSE`.
- **`platform_schedules`** (`Flyway V104`) gains `owner VARCHAR(255)` to track the creating/last-editing principal for legacy/application schedules.
- **`blueprint_definitions`** (`Flyway V104`) gains `rules_author VARCHAR(255)`: the server-recorded account that last saved a custom blueprint (§3.5).
- **Tree automation objects** (`SCHEDULE`, `WORKFLOW`, `CORRELATOR`, `PROCESS_PROGRAM`) store `owner` as a system variable; **`BindingRule`** gains an `author` field.
- All `owner` / `author` fields are server-assigned and cannot be forged via request payloads (see §3.5). Non-admins cannot change them through direct variable writes (`PUT`/`PATCH /api/v1/objects/by-path/variables`) either.

### 3.2 `FunctionInvocationScope` & Unified Enforcement in `FunctionService`

- `FunctionInvocationScope` maintains a stack of **invocation frames** alongside explicit `systemTrusted`:
  - Each frame records the effective `Authentication` (`caller`), whether the current frame is `nested`, whether elevation came from an explicit `runAs` function (`runAsElevated`), and the `runAs` owner name.
  - `isNested()` **no longer** grants privilege bypasses.
- **Unified invocation path**:
  - `ApplicationFunctionRuntime` routes nested `ScriptExecutionContext.invokeFunction` and `ScriptFunctionHandler.nestedContext` through `FunctionService.invoke(...)` with propagated call depth. Every path uses the same limit (`ScriptExecutionContext.requireCallDepthWithinLimit`): depth `MAX_CALL_DEPTH` (8) is allowed, one more fails.
  - `FunctionService.invoke(objectPath, functionName, input)` checks authorization for **every** call (direct, nested, expression, schedule, workflow, correlator, webhook):
    1. Resolve the active principal (explicit `FunctionInvocationScope` principal -> `SecurityContextHolder` -> fail closed when RBAC is enabled or a principal exists, except legitimate `systemTrusted`).
    2. Enforce tenant isolation (`ObjectTreeTenantContext` / `TenantScopeService`).
    3. Enforce `ObjectAccessService.requireMemberInvoke(objectPath, invokeRoles, principal)` (covering object `INVOKE` ACL + `invokeRoles`) and `FunctionInvokeAccessService.guardScriptOnlyFunction(...)` (`executeQuery`).
    4. If the resolved target function has `runAs == true`, bind `VariableAclRequestContext.callAsMember` and the inner `FunctionInvocationScope` elevation frame to the **live principal of `owner`**: an account in `PlatformUserStore` that is enabled and still holds `admin`, or the server-only owner `ispf:system` (§3.5). A missing owner, an owner not in the store, a disabled owner, or a demoted owner is refused with `403`. A name alone never grants anything: an owner called `admin` or `system` that is not a stored admin account is refused. In tenant scope the elevation is capped to `tenant-admin` inside that tenant.
    5. Otherwise (`runAs == false`), run the function body (including nested variable reads/writes, `PulseVariableFunctionHandler`, `PlatformScriptBridge`, `PlatformRefExecutor`, and nested function invokes) strictly under `VariableAclRequestContext.callAsMember(caller, ...)` with **no** elevation.
- **Deployed rows are authoritative.** When an `application_functions` row executes, its own `owner` / `run_as` decide; a row without an owner never borrows the owner of the tree descriptor at the same path, so a `run_as` row without an owner is refused.
- **Nested calls from inside a `runAs` function: one principal for the check and the execution.** The invoke check (tenant scope, `INVOKE` ACL, `invokeRoles`) and the execution of a nested call always use the same principal:

  | Nested target | Checked as | Executes as |
  |---------------|-----------|-------------|
  | `runAs = true` | the origin caller | the target's owner (step 4) |
  | script-only function (`executeQuery` etc.) | the elevated principal | the elevated principal |
  | any other function | the origin caller | the origin caller |

  So elevation reaches only what the admin-owned `runAs` function does itself and the script-only helpers it calls; an ordinary function it calls cannot be used to reach anything the origin caller could not reach directly, and a nested `runAs` function must be invocable by the origin caller.

### 3.3 Author-Time & Deploy-Time Protections

1. **Tree function writes (`ObjectVariableService.upsertFunction` / `deleteFunction`, `ObjectBehaviorController`, `AgentFunctionTools`)**:
   - Require `WRITE` on the object **and**, when the caller is not a global `admin`:
     - If updating/deleting an existing function, the caller **must** satisfy the existing function's `INVOKE` ACL and `invokeRoles`, and the existing function **must not** have `runAs = true`.
     - The saved descriptor **must not** have `runAs = true` (non-admin requests with `runAs = true` are rejected with `403`/`IllegalArgumentException` — preventing both setting `runAs` and keeping `runAs` via partial updates or backdoor-then-lose-`WRITE`).
     - `owner` is set server-side to the modifying caller's username (never spoofable).
2. **Script save-time target validation (`FunctionScriptValidator`)**:
   - Implement the `invoke_function` case in `validateResolvedStep` (after `normalizeAliases`).
   - Validate static `objectPath` / `functionName` / `ref` structure and, when an authoring `Authentication` is supplied (and is not `admin`), verify the author can invoke each static nested target at save time (defense in depth alongside runtime enforcement).
3. **Bundle, application function & blueprint deploys (`ApplicationController`, `ApplicationBundleDeployService`, `BundleArtifactDeployers`, `PackageController`, `SolutionCatalogController`, `BlueprintController`, `BlueprintEngine`, `Agent*Tools`)**:
   - Any bundle deploy, bundle rollback, bundle object update, single app function deploy/rollback, package import, or blueprint create/update/from-object/apply containing `runAs = true` functions—or overwriting/rolling back over an existing `runAs = true` or un-invocable function—requires global `admin`.
   - Application functions record `owner` and `runAs` in `application_functions`. `ApplicationFunctionRuntime.ensureDescriptor` copies them exactly onto a body-less tree mirror, and never onto a tree descriptor that has its own body: that body is what `FunctionService` executes, so it keeps its own `owner` / `runAs`.
   - Non-admins cannot shadow or delete an `application_functions` entry owned by an admin or another owner via tree `PUT`/`DELETE /api/v1/objects/by-path/functions` (`ObjectVariableService.assertNonAdminCanModifyFunction`), and cannot apply or instantiate a blueprint carrying `runAs = true` functions (direct or inherited via `BlueprintEngine.flattenInheritance`).
   - `FunctionController` (`invoke` / `invoke-batch`) resolves tenant virtual paths via `TenantVirtualRootService.toCanonical` and enforces `TenantScopeService.requirePathInScope` alongside `FunctionInvokeAccessService.requireDirectInvoke`.

### 3.4 Author-Scoped Execution for Schedules, Bindings, Workflows, Correlators & Process Programs

- **Schedules**: `PlatformScheduleController` and `ScheduleObjectController` enforce tenant/object ACLs and record `owner` from the authenticated caller (rejecting non-admin edits to admin-owned schedules or `owner` spoofing). `PlatformSchedulerService` runs scheduled functions **as the stored `owner`** (`VariableAclRequestContext.callAsMember` + `FunctionInvocationScope`), never `systemTrusted`.
- **Binding rules**: Tighten `PUT/DELETE /api/v1/objects/by-path/binding-rules` from `ROLES_READ` to `ROLES_CONFIG` (`IspfAuthorizationRules`); enforce `tenantVirtualRootService` & `tenantScopeService` in `BindingRulesController`; store `author` on each `BindingRule` (preventing non-admin modification/deletion of an unprivileged-inaccessible or admin-authored rule without re-authoring/rejecting); evaluate expressions, `call(...)`, `fire(...)`, and variable writes in `BindingRuleEngine`, `BindingPeriodicScheduler`, and `MqttGatewayIngressDispatchService` **as the rule author**.
- **Workflows**: Enforce `TenantScopeService` & `ObjectAccessService` in `WorkflowController`; record workflow `owner` on creation/BPMN/trigger edits; remove `FunctionInvocationScope.runSystemTrusted`/`callSystemTrusted` from `WorkflowTaskExecutor`; run service tasks, cron/event/webhook/retry/timer triggers as the workflow `owner`, and user task actions as the completing user (falling back to workflow `owner` only for system-driven steps).
- **Event correlators & process programs**: Record `owner` on creation/edits; execute `EventCorrelatorService` actions and `ProcessProgramRunner` evaluations/`writeOutput` as the stored `owner`.
- **Unknown owners fail closed.** With RBAC enabled, an artifact with no owner and an artifact whose owner is not in `PlatformUserStore` (deleted account, or an account known only to an external identity provider) run as `ispf:unowned` with **no roles**: every access-checked action is denied, and a rate-limited WARN names the artifact. There is no fallback to `operator` or any other role. A disabled owner is refused with `403`. With RBAC disabled nothing is enforced, as before.
- Running a workflow never claims ownership of it: the `owner` variable is created blank when missing and is only written by an edit.

### 3.5 Owner identity and the system owner

- The server writes every `owner` / `author`: the authenticated caller on create or edit; on writes without a caller (platform bootstrap, startup sync, built-in blueprint materialization) the existing owner, or `ispf:system` when there is none and RBAC is enabled. Values in request payloads are ignored on every path: tree function `PUT`, bundle deploy and package import (function descriptors and blueprint functions), blueprint create/update, legacy and tree schedule upserts, and binding rules.
- `ispf:system` is a reserved, server-only owner. It cannot be a local username (usernames match `[a-z0-9._-]`), payloads cannot set it, and even a global admin's write records the admin's own name. Principals whose name starts with `ispf:` (for example a JWT subject) are never recorded as authors. The execution principal for `ispf:system` is a dedicated token type (`SystemOwnerAuthenticationToken`), not a name check. It runs as `admin`, capped to `tenant-admin` inside the artifact's tenant.
- Edit and delete guards treat `ispf:system` like an admin owner, with one exception (`AuthorPrincipalResolver.isOwnerProtectedFromCaller`): inside a tenant partition the tenant's own `tenant-admin` may change a system-owned artifact, because it only ever ran as that tenant's `tenant-admin`; the edit makes the `tenant-admin` its owner. Other tenant users stay blocked.
- Binding rules materialized from a custom (non-built-in) blueprint take their author from the blueprint. Every save of a custom blueprint records the saving account in `blueprint_definitions.rules_author` (no caller: the stored value, else `ispf:system`); the payload cannot set it. When a rule is rewritten without a caller (startup sync after a restart, platform deploys), it gets the `rules_author` of the most derived blueprint that defines it, so an admin- or system-authored rule keeps its author across restarts, and a rule whose blueprint a developer edited runs as that developer. A blueprint row saved before V104 has no `rules_author`; its rules keep the author the backfill gave them. With no caller there is no edit-rights check on these rewrites, because the author comes from the blueprint, not from a request.
- Admin-only platform backup restore (`/api/v1/platform/backup/import`, `/import-node`) restores the recorded owners as they are. Restoring a backup is an admin action, and the restored `runAs` owners are re-checked against the user store on every call.

### 3.6 Upgrade backfill (V104)

Before V104 these artifacts had no owner and ran as trusted system code. Leaving them owner-less would make them run with no roles after the upgrade, so:

- `V104` sets `platform_schedules.owner = 'ispf:system'` on every existing row (platform rows keep running as admin, tenant rows stay capped to their tenant), and sets `application_functions.owner` to the app's latest human deployer recorded by `V102` (`deployed_by`, not `actor_kind = 'system'`). Every existing deployed row has `run_as = FALSE`, so no function gains elevation.
- `AutomationOwnerBackfill` runs once, on the first start with RBAC enabled, before schedulers tick, independently of demo fixtures (`ispf.bootstrap.fixtures-enabled`; in a cluster one replica at a time holds the `platform_owner_backfill` lease, renewed for the whole pass; a replica that loses it stops and leaves the marker for the next start): each owner-less `SCHEDULE`, `WORKFLOW`, `CORRELATOR`, `PROCESS_PROGRAM` and each binding rule without an author gets its node's last editor when that is an enabled local account, otherwise `ispf:system`. Existing owners are never changed. A WARN log summarises the assignments. The `platform_upgrade_tasks` marker row is deleted only when every object succeeded, so artifacts that lose their owner later stay owner-less. If any object fails, an ERROR is logged, the marker stays, and the whole pass runs again on the next start; it only fills blank owners, so objects already done are unchanged.
- Operator steps: [release-upgrade](../en/release-upgrade.md#platform-upgrade-automation-owners-v104).

---

## 4. Verification Suites Added

- `packages/ispf-server/src/test/java/com/ispf/server/application/script/FunctionScriptValidatorTargetAuthzTest.java` — save-time target validation (`invoke_function` / `invoke` normalization and static author invoke checks).
- `packages/ispf-server/src/test/java/com/ispf/server/function/FunctionAuthorizationAndRunAsApiTest.java` — tree/deployed `runAs` and `invokeRoles` edit/shadowing guards, `runAs` elevation and drop-back on nested non-`runAs` calls, owner demotion fail-closed, bundle/rollback/blueprint/apply/instantiate `runAs` rejection, and `MqttGatewayIngressDispatchService` author-scoped execution.
- `packages/ispf-server/src/test/java/com/ispf/server/function/TenantFunctionRunAsIsolationApiTest.java` — isolated multi-tenant test confirming `tenant-admin` cannot create `runAs` functions and global admin `runAs` elevation inside a tenant caps to `ROLE_tenant-admin` within that tenant's scope.
- `packages/ispf-server/src/test/java/com/ispf/server/security/AuthorScopedAutomationAuthzApiTest.java` — binding-rule `ROLES_CONFIG` + author stamping + runtime author ACL enforcement, schedule `owner` stamping + scheduler author execution, `PROCESS_PROGRAM` author-scoped execution, and event correlator / BPMN workflow author/caller ACL enforcement.
- `packages/ispf-server/src/test/java/com/ispf/server/security/AutomationOwnerIntegrityApiTest.java` — spoofed `owner: "admin"` / `"ispf:system"` in a bundle, a blueprint and a tree function is replaced by the caller; a deleted or unknown author resolves to zero roles (no `operator` fallback) and its schedule is denied; names `system` / `root` are not admin owners; a deployed `runAs` row without a stored admin owner is denied instead of borrowing the tree owner; the one-shot owner backfill; reserved `ispf:` principal names.
- `AutomationOwnerIntegrityApiTest` also covers custom-blueprint rule authors (admin, `ispf:system`, a later developer edit) surviving a restart sync, and `ensureDescriptor` never copying a deployed row's elevation onto a tree body.
- `FunctionAuthorizationAndRunAsApiTest.nestedCallsInsideRunAsAreCheckedAndExecutedAsOneRuleAndDepthIsCapped` — nested calls from a `runAs` function: an admin-only target is denied to the origin operator, a nested `runAs` target writes as its own owner, and recursion stops at the call depth limit.
- `AutomationOwnerBackfillWithoutFixturesTest` — the backfill runs and clears its marker with `fixtures-enabled=false`.
- `packages/ispf-server/src/test/java/com/ispf/server/object/AutomationOwnerBackfillRetryTest.java` — the backfill keeps its marker when an object fails and clears it after a fully successful retry.
- `packages/ispf-server/src/test/java/com/ispf/server/relational/V104OwnerBackfillMigrationTest.java` — V104 SQL backfill on a database migrated to V103 with legacy rows.
- `packages/ispf-server/src/test/java/com/ispf/server/application/script/ScriptCallDepthLimitTest.java` — the single call-depth rule.
