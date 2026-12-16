# Adding a catalog ObjectType (MIMIC / WORKFLOW pattern → SIM_MODEL)

End-to-end checklist for a new platform catalog leaf type such as `SIM_MODEL`, copied from shipped patterns:

| Role | MIMIC (simpler) | WORKFLOW (heavier) |
|------|-----------------|-------------------|
| Folder + leaf | `MIMICS` / `MIMIC` | `WORKFLOWS` / `WORKFLOW` |
| Catalog path | `root.platform.mimics` | `root.platform.workflows` |
| Intrinsic model | `mimic-v1` | `workflow-v1` |
| Document variable | `diagram` (JSON string) | `bpmnXml` (+ many excellence vars) |
| Domain service | `MimicService` in `ispf-server` | `WorkflowService` in `ispf-server-workflow` |
| Dedicated REST | `/api/v1/mimics` | `/api/v1/workflows` |
| Bundle section | via `objects[]` (no `mimics[]`) | dedicated `workflows[]` |

Prefer **MIMIC** when the artifact is a JSON document on a tree node. Prefer **WORKFLOW** when you also need a separate Gradle module, JDBC instance tables, SPI seams, and platform jobs.

---

## 1. ObjectType enum + folder types

**File:** `packages/ispf-core/src/main/java/com/ispf/core/object/ObjectType.java`

```java
/** SCADA mimic catalog folder. */
MIMICS,
MIMIC,
/** Workflow catalog folder. */
WORKFLOWS,
WORKFLOW,
```

For `SIM_MODEL`, add a folder + leaf pair the same way:

```java
/** Simulation model catalog folder. */
SIM_MODELS,
SIM_MODEL,
```

### Bootstrap the catalog folder

**File:** `packages/ispf-server/src/main/java/com/ispf/server/bootstrap/PlatformBootstrap.java`

```java
register(tree, "root.platform.mimics", ObjectType.MIMICS, null);
register(tree, "root.platform.workflows", ObjectType.WORKFLOWS, null);
```

Also update:

| Touch point | Path |
|-------------|------|
| Display name / description | `packages/ispf-server/.../bootstrap/SystemObjectDescriptions.java` |
| Default sort order | `packages/ispf-server/.../bootstrap/PlatformCatalogSortOrder.java` |
| Path → type migration helper | `packages/ispf-server/.../object/SystemObjectTypeResolver.java` (`BY_EXACT_PATH`) |

`SystemObjectTypeResolver` today maps `root.platform.workflows` but not `mimics`; when adding `SIM_MODELS`, put the folder path in `BY_EXACT_PATH` explicitly.

---

## 2. SystemIntrinsicBlueprints + model version string

**File:** `packages/ispf-plugin-blueprint/src/main/java/com/ispf/plugin/blueprint/SystemIntrinsicBlueprints.java`

```java
public static final Set<String> NAMES = Set.of(
        // ...
        "mimic-v1",
        "report-v1",
        "workflow-v1"
);

private static final Map<ObjectType, String> BY_OBJECT_TYPE = Map.ofEntries(
        // ...
        Map.entry(ObjectType.MIMIC, "mimic-v1"),
        Map.entry(ObjectType.REPORT, "report-v1"),
        Map.entry(ObjectType.WORKFLOW, "workflow-v1"),
        // ...
);
```

For `SIM_MODEL`, add `"sim-model-v1"` to `NAMES` and `Map.entry(ObjectType.SIM_MODEL, "sim-model-v1")`.

### Define the intrinsic blueprint (variables)

**File:** `packages/ispf-server/src/main/java/com/ispf/server/plugin/blueprint/BlueprintBootstrap.java`

MIMIC model (pattern to copy):

```java
static BlueprintDefinition buildMimicModel() {
    return new BlueprintDefinition(
            UUID.randomUUID().toString(),
            "mimic-v1",
            "SCADA mimic diagram with symbol library and live bindings",
            BlueprintType.MIXIN,
            ObjectType.MIMIC,
            "",
            List.of(
                    BlueprintVariableDefinition.of("title", /* ... */, STRING_VALUE_SCHEMA, /* ... */),
                    BlueprintVariableDefinition.of("refreshIntervalMs", /* ... */, INTEGER_VALUE_SCHEMA, /* ... */),
                    BlueprintVariableDefinition.of(
                            "diagram",
                            "SCADA mimic diagram JSON (symbols, connections, bindings)",
                            "config",
                            STRING_VALUE_SCHEMA,
                            true,
                            true,
                            DataRecord.single(STRING_VALUE_SCHEMA, Map.of("value", MimicLayouts.EMPTY_MIMIC))
                    )
            ),
            List.of(), List.of(), List.of(),
            SystemIntrinsicBlueprints.parameters(),
            Instant.now(), Instant.now()
    );
}
```

Register on bootstrap if missing:

```java
if (blueprintRegistry.findByName("mimic-v1").isEmpty()) {
    blueprintEngine.createBlueprint(buildMimicModel().withSystemIntrinsicFlag());
}
```

WORKFLOW’s `workflow-v1` is built in the same class (`bpmnXml`, `triggerJson`, `status`, …). Extra “excellence” variables (`inputSchemaJson`, `webhookSlug`, …) are ensured later by `SystemObjectStructureService`, not only by the blueprint.

### Apply structure on demand

**File:** `packages/ispf-server/src/main/java/com/ispf/server/plugin/blueprint/SystemObjectStructureService.java`

```java
@Transactional
public void ensureMimicStructure(String path) {
    if (objectManager.require(path).getVariable("diagram").isPresent()) {
        return;
    }
    applyIntrinsic("mimic-v1", path);
}

@Transactional
public void ensureWorkflowStructure(String path) {
    if (objectManager.require(path).getVariable("bpmnXml").isEmpty()) {
        applyIntrinsic("workflow-v1", path);
    }
    ensureWorkflowExcellenceVariables(path);
    ensureOwnerVariable(path);
}
```

`applyIntrinsic` looks up the blueprint by name and calls `BlueprintEngine.applyIntrinsicStructure`.

Create call sites always pass the version string:

```java
objectManager.create(parent, name, ObjectType.MIMIC, display, "", "mimic-v1");
objectManager.create(parent, name, ObjectType.WORKFLOW, display, "", "workflow-v1");
```

---

## 3. Domain service: create object, JSON variable, validation

### MimicService (copy this for SIM_MODEL document storage)

**Files:**

- `packages/ispf-server/src/main/java/com/ispf/server/mimic/MimicService.java`
- `packages/ispf-server/src/main/java/com/ispf/server/mimic/MimicDiagramJsonSupport.java`
- `packages/ispf-server/src/main/java/com/ispf/server/mimic/MimicLayouts.java`

Pattern:

1. Ensure type + intrinsic variables.
2. Read/write a string variable via `ObjectManager.setVariableValue` + `DataRecord.single`.
3. Validate JSON before write (`requireDiagramJson` → parse + bounds).

```java
@Transactional
public MimicView saveDiagram(String path, String diagramJson) {
    requireDiagramJson(diagramJson);
    ensureMimicStructureInternal(path);
    objectManager.setVariableValue(
            path,
            "diagram",
            DataRecord.single(DIAGRAM_SCHEMA, Map.of("value", diagramJson))
    );
    return getMimic(path);
}
```

Create-if-missing:

```java
objectManager.create(parent, name, ObjectType.MIMIC, display, "", "mimic-v1");
ensureMimicStructureInternal(trimmed);
saveDiagram(trimmed, MimicLayouts.EMPTY_MIMIC);
```

### WorkflowService (heavier: parse engine + JDBC instances)

**File:** `packages/ispf-server-workflow/src/main/java/com/ispf/server/workflow/WorkflowService.java`

Uses SPI `WorkflowObjectAccess` (implemented in server as `WorkflowObjectAccessService`) so the workflow module does **not** depend on `ispf-server`. Document field is `bpmnXml`; save parses via `WorkflowEngine.parse` then writes the variable.

### Shared write validation (ObjectVariableConstraint)

**Interface:** `packages/ispf-server/src/main/java/com/ispf/server/object/ObjectVariableConstraint.java`

All persisted / runtime variable writes go through `ObjectVariableService` → `ObjectVariableConstraintRegistry`. Do **not** put the only check in the REST controller.

Example: `packages/ispf-server/src/main/java/com/ispf/server/workflow/WorkflowVariableConstraint.java`

```java
@Component
public class WorkflowVariableConstraint implements ObjectVariableConstraint {
    @Override
    public boolean applies(PlatformObject node, String variableName) {
        return node != null
                && node.type() == ObjectType.WORKFLOW
                && NAMES.contains(variableName); // bpmnXml, status, webhookSlug, ...
    }

    @Override
    public DataRecord validateAndNormalize(PlatformObject node, String variableName, DataRecord value) {
        // throw IllegalArgumentException → HTTP 400
    }
}
```

For a SIM_MODEL document variable, add e.g. `SimModelDocumentConstraint` that applies to `ObjectType.SIM_MODEL` + `"document"` (or whatever name you choose).

---

## 4. Bundle schema + deploy upsert

### Workflows: first-class manifest section

**Records:** `packages/ispf-server/.../application/bundle/ApplicationBundleDeployService.java`

```java
public record BundleManifest(
        // ...
        List<BundleDashboard> dashboards,
        List<BundleWorkflow> workflows,   // <-- dedicated
        // ...
) {}

public record BundleWorkflow(
        String path,
        String bpmnXml,
        String status,
        String operatorAppId,
        String title,
        String inputSchemaJson,
        String outputSchemaJson,
        String toolDescription,
        String sideEffectClass,
        String webhookSlug
) {}
```

**Upsert path:**

1. `BundleTreeArtifactsApplier` iterates `manifest.workflows()` → `ApplicationBundleMetadataService.deployWorkflow`.
2. `deployWorkflow` creates the leaf if missing, ensures structure, saves BPMN, applies excellence contract, status, operator app.

```java
ensureLeafObject(workflow.path(), ObjectType.WORKFLOW, displayName, "workflow-v1");
workflowService.ensureWorkflowStructure(workflow.path());
if (workflow.bpmnXml() != null && !workflow.bpmnXml().isBlank()) {
    workflowService.saveBpmn(workflow.path(), workflow.bpmnXml());
}
```

Also wire:

- `BundleManifestValidator` (section presence + BPMN path checks)
- `BundleDeployPreflight` (`dryRunWorkflows`)
- `ApplicationBundlePullFromTreeService` (section `"workflows"`)

### Mimics: no `mimics[]` section

Mimics ship as ordinary `objects[]` entries (and optional later variable writes). From `docs/en/scada.md`:

> `MIMIC` object in manifest `objects[]` with `templateId: mimic-v1`

`ApplicationBundleMetadataService.deployObject` ensures dashboard/workflow structure after create; for a new type add a similar `if (type == ObjectType.SIM_MODEL)` branch **or** introduce a dedicated `simModels[]` section modeled on `workflows[]` if the document is large and needs its own upsert fields.

Example object entry (`examples/storetwin/bundle.json`):

```json
{
  "parentPath": "root.platform.mimics",
  "name": "storetwin-floor",
  "type": "MIMIC",
  "displayName": "StoreTwin · схема зала"
}
```

---

## 5. REST controllers

### Mimic (minimal CRUD on document fields)

**File:** `packages/ispf-server/src/main/java/com/ispf/server/api/MimicController.java`

```java
@RestController
@RequestMapping("/api/v1/mimics")
public class MimicController {
    @GetMapping("/by-path")
    public MimicService.MimicView get(@RequestParam String path) { ... }

    @PutMapping("/by-path/diagram")
    public MimicService.MimicView saveDiagram(..., Authentication authentication) {
        mimicService.ensureMimicStructure(path);
        variableMemberAccessService.requireWrite(path, "diagram", authentication);
        return mimicService.saveDiagram(path, request.diagramJson());
    }

    @PutMapping("/by-path/title")
    public MimicService.MimicView saveTitle(...) { ... }
}
```

Object creation itself stays on `POST /api/v1/objects` with `type: MIMIC`, `templateId: mimic-v1`.

### Workflow (richer lifecycle)

**Files:**

- `packages/ispf-server/src/main/java/com/ispf/server/api/WorkflowController.java` — `/api/v1/workflows`
- `packages/ispf-server/src/main/java/com/ispf/server/api/WorkflowInstanceController.java`
- `packages/ispf-server/src/main/java/com/ispf/server/api/WorkflowWebhookController.java`

Core routes: `GET /by-path`, `PUT /by-path/bpmn`, `PUT /by-path/status`, `POST /by-path/run`, plus tool/webhook surfaces.

For `SIM_MODEL`, start with the MimicController shape unless you need run/instance APIs.

---

## 6. Web console

### types.ts

**File:** `apps/web-console/src/types.ts`

```ts
export type ObjectType =
  | "WORKFLOWS"
  | "WORKFLOW"
  // ...
  | "MIMICS"
  | "MIMIC"
  // add: | "SIM_MODELS" | "SIM_MODEL"
```

### systemFolderConfig.ts

**File:** `apps/web-console/src/utils/platform/systemFolderConfig.ts`

Add the folder type to `CATALOG_CONTAINER_TYPES`, the exact path to `EXACT_CATALOG_PATHS`, and the path→type map:

```ts
"root.platform.mimics": "MIMICS",
"root.platform.workflows": "WORKFLOWS",
```

### createObjectMode.ts

**File:** `apps/web-console/src/utils/object/createObjectMode.ts`

| Helper | MIMIC / WORKFLOW pattern |
|--------|--------------------------|
| Roots | `MIMICS_ROOT = "root.platform.mimics"`, `WORKFLOWS_ROOT = "...workflows"` |
| `defaultObjectTypeForParent` | under mimics → `"MIMIC"`; under workflows → `"WORKFLOW"` |
| `platformTypesForParent` | constrain create dialog to that leaf type |
| `CONTAINER_OBJECT_TYPES` | include `"MIMICS"` / `"WORKFLOWS"` |
| `resolveCreateLabelKind` | `"mimic"` / `"workflow"` i18n keys |
| `instanceTypeTargetsForParent` | filter instance types by leaf type |

Mimics hide the type field (`showsCreateTypeField` returns false when `parentPath.endsWith(".mimics")`).

### EditorWorkspace.tsx

**File:** `apps/web-console/src/shell/EditorWorkspace.tsx`

```tsx
case "WORKFLOW":
  return <WorkflowBuilder path={editor.path} ... />;
case "MIMIC":
  return (
    <MimicEditorPanel
      path={editor.path}
      title={editor.title}
      onClose={close}
      onOpenProperties={openProperties}
    />
  );
```

Related UI:

- Mimic editor: `apps/web-console/src/components/scada/MimicEditorPanel.tsx`
- Workflow editor: `apps/web-console/src/components/workflow/WorkflowBuilder.tsx` (lazy-loaded)
- Tree icons: `apps/web-console/src/components/icons/objectTreeIconCatalog.ts` (`case "MIMIC"` / `"WORKFLOW"`)

Also add i18n keys under explorer context-menu create labels and system-folder meta.

---

## 7. ispf-server-workflow module wiring

Workflow runtime lives in a **separate** library so it cannot depend on `ispf-server`. Mimic stays inside `ispf-server` (simpler). For SIM_MODEL, keep it in-server unless you need the same isolation.

### settings.gradle.kts

```kotlin
include(
    // ...
    "packages:ispf-server-workflow",
    "packages:ispf-plugin-workflow",
    // ...
)
```

### packages/ispf-server/build.gradle.kts

```kotlin
implementation(project(":packages:ispf-server-workflow"))
implementation(project(":packages:ispf-plugin-workflow"))
```

### packages/ispf-server-workflow/build.gradle.kts

```kotlin
// Package name stays com.ispf.server.workflow so component scan and existing
// imports do not change. This module must not depend on ispf-server.
dependencies {
    api(project(":packages:ispf-core"))
    api(project(":packages:ispf-plugin-workflow"))
    api(project(":packages:ispf-persistence"))
    api(project(":packages:ispf-server-spi"))
    api(project(":packages:ispf-server-config"))
    // Spring starter, JDBC, Jackson — not ispf-server
}
```

### SPI seam

- Interface: `packages/ispf-server-spi/src/main/java/com/ispf/server/spi/WorkflowObjectAccess.java`
- Impl in server: `packages/ispf-server/.../object/WorkflowObjectAccessService.java`

`WorkflowService` talks only to the SPI for tree/variable/structure access.

BPMN engine plugin: `packages/ispf-plugin-workflow`.

---

## 8. PlatformJobService / PlatformJobWorkerScheduler

**Files:**

- `packages/ispf-server/src/main/java/com/ispf/server/platform/PlatformJobService.java`
- `packages/ispf-server/src/main/java/com/ispf/server/platform/PlatformJobWorkerScheduler.java`
- `packages/ispf-server/src/main/java/com/ispf/server/api/PlatformJobController.java`
- Config: `packages/ispf-server-config/.../ClusterProperties.java`
- Table: `platform_jobs` in `db/migration/postgresql/V1__baseline.sql` (from historical V62)

### Status enum

```java
public enum JobStatus {
    QUEUED,
    RUNNING,
    COMPLETED,
    FAILED
}
```

### Submit API

```java
public static final String TYPE_REPORT_RUN = "report_run";

@Transactional
public UUID submit(String jobType, Map<String, Object> payload, String createdBy) { ... }

@Transactional
public UUID submitReportRun(String reportPath, Map<String, Object> parameters, String createdBy) {
    Map<String, Object> payload = new LinkedHashMap<>();
    payload.put("path", reportPath);
    payload.put("parameters", parameters == null ? Map.of() : parameters);
    return submit(TYPE_REPORT_RUN, payload, createdBy);
}
```

For a new job type: add a `TYPE_*` constant, a `submitX(...)` helper that builds the payload, and a branch in the worker.

### Claim + reclaim TTL

```java
Duration runningTtl = Duration.ofSeconds(clusterProperties.jobRunningTtlSeconds());
Instant expiresAt = now.plus(runningTtl);
// UPDATE ... SET status=RUNNING, holder_id=?, expires_at=? WHERE status=QUEUED
```

Reclaim of stuck RUNNING rows:

```java
public int recoverExpiredRunningJobs() {
    // SET status=QUEUED, holder_id=NULL, expires_at=NULL
    // WHERE status=RUNNING AND expires_at <= now
}
```

Default TTL: **`jobRunningTtlSeconds = 1800`** (30 minutes) on `ClusterProperties`.

Other knobs: `jobConsumerEnabled`, `jobPollMs` (default 2000), `jobMaxConcurrent`, elastic min/max. Consumer gate: `isJobConsumerActive()` (requires `JOBS` capability when clustering is on).

### Worker dispatch

```java
@Scheduled(fixedDelayString = "${ispf.cluster.job-poll-ms:2000}")
public void poll() {
    if (!clusterProperties.isJobConsumerActive()) return;
    jobService.recoverExpiredRunningJobs();
    // claimNextJob → executor → execute → completeJob / failJob
}

private Map<String, Object> execute(PlatformJobService.ClaimedJob job) {
    if (PlatformJobService.TYPE_REPORT_RUN.equals(job.jobType())) {
        // reportService.run(...)
    }
    throw new IllegalArgumentException("Unsupported job type: " + job.jobType());
}
```

Status polling for clients: `GET /api/v1/platform/jobs/{jobId}` → `JobView.toApiMap`.

---

## 9. Flyway migration pattern

### Latest PostgreSQL version

As of this writing the newest script is:

`packages/ispf-server/src/main/resources/db/migration/postgresql/V104__function_and_schedule_authz.sql`

Add the next as **`V105__…sql`** in the same folder (and mirror under `mssql` / `mysql` / `oracle` when those dialects need equivalent DDL).

### How H2 inherits PostgreSQL

**File:** `packages/ispf-server/src/main/resources/db/migration/h2/README.md`

1. Flyway locations for H2: `classpath:db/migration/h2` **then** `classpath:db/migration/postgresql` (`H2Dialect.flywayLocations()`).
2. H2 runs in PostgreSQL compatibility mode.
3. Put H2-only overrides under `db/migration/h2/` only when the PG script is incompatible.
4. PostgreSQL-only bodies wrap in placeholders `${rls_block_start}` / `${rls_block_end}` so H2 sees a block comment (`FlywayDialectConfiguration`).

You normally **do not** copy V105 into `h2/`; H2 loads the postgresql pack automatically.

Example new table (follow `platform_jobs` style from baseline):

```sql
CREATE TABLE sim_model_runs (
    run_id       UUID PRIMARY KEY,
    model_path   VARCHAR(512) NOT NULL,
    status       VARCHAR(32)  NOT NULL,
    -- ...
    created_at   TIMESTAMP NOT NULL
);
```

---

## 10. Example application bundle (functions + reports + SINGLETON hub)

**Canonical example:** `examples/storetwin/bundle.json`

Structure:

| Section | Role |
|---------|------|
| `blueprints[]` | `type: "SINGLETON"`, `name: "storetwin-hub-v1"`, `targetObjectType: "CUSTOM"` |
| `functions[]` | `objectPath: "root.platform.singleton-blueprints.storetwin-hub-v1"`, script/`descriptor` |
| `reports[]` | SQL reports under `root.platform.reports.*` |
| `objects[]` | tree leaves (including `MIMIC` under `root.platform.mimics`) |
| `dashboards[]` / `operatorUi` | operator surfaces that call hub functions via BFF |

Hub blueprint excerpt:

```json
{
  "name": "storetwin-hub-v1",
  "description": "Application logic hub (BFF) — not a driver DEVICE",
  "type": "SINGLETON",
  "targetObjectType": "CUSTOM",
  "variables": []
}
```

Function excerpt:

```json
{
  "objectPath": "root.platform.singleton-blueprints.storetwin-hub-v1",
  "functionName": "st_getStore",
  "version": "ui1",
  "descriptor": { "inputSchema": { ... }, "outputSchema": { ... } },
  "source": { "type": "script", "body": "{...steps...}" }
}
```

Report excerpt:

```json
{
  "reportId": "st-equipment",
  "title": "Оборудование торгового зала",
  "query": "SELECT code, name, ... FROM st_equipment WHERE store_id = 'st-101'",
  "columns": [ { "field": "code", "label": "Код" } ]
}
```

Also see `examples/tank-farm/bundle.json` for another SINGLETON hub + functions pattern.

**Logic-object rule:** the hub must **not** be `ObjectType.DEVICE`. Prefer SINGLETON under `root.platform.singleton-blueprints.{name}` (see ADR-0060 / `docs/en/application-principles.md`).

---

## 11. Excel export (minimal xlsx API)

### Tabular export from a report run map

**File:** `packages/ispf-server/src/main/java/com/ispf/server/report/ReportTableExport.java` (package-private)

Public entry via `ReportService`:

```java
public byte[] exportXlsxTable(String path, Map<String, Object> parameters) {
    Map<String, Object> result = run(path, parameters);
    return ReportTableExport.toXlsxTable(result);
}
```

`result` shape: `columns` (`field`/`label`), `rows`, optional `title` / `truncated`.

Core write:

```java
static byte[] toXlsxTable(Map<String, Object> result) {
    return toWorkbookTable(result, XSSFWorkbook::new, "XLSX");
}
// XSSFWorkbook → sheet "Report" → header + rows → workbook.write(ByteArrayOutputStream)
```

### Template fill (Band1 named range)

**File:** `packages/ispf-server/src/main/java/com/ispf/server/report/PoiSpreadsheetTemplateEngine.java`

```java
public TemplateExportResult fill(
        ReportService.ReportView report,
        ReportTemplateStore.StoredTemplate template,
        List<Map<String, Object>> rows,
        ReportExportFormat ignoredOutputFormat
) {
    // open workbook → requireBand1 → fill ${Band1.FIELD} / ${FIELD} → writeWorkbook → bytes
}
```

Supports `xlsx` / `xls`. PDF path converts spreadsheet bytes via `LibreOfficeDocumentConverter` in `ReportExportService`.

For SIM_MODEL results that are already a column/row map, call `ReportTableExport`-style POI code (or factor a small shared helper) rather than inventing a second spreadsheet stack.

---

## 12. FunctionHandler for built-in hub functions

**Interface:** `packages/ispf-server/src/main/java/com/ispf/server/function/FunctionHandler.java`

```java
public interface FunctionHandler {
    boolean supports(String objectPath, String functionName);
    DataRecord invoke(String objectPath, String functionName, DataRecord input);
}
```

**Dispatch:** `FunctionService` injects `List<FunctionHandler>` (all `@Component` implementations) and picks the first whose `supports` returns true.

Minimal built-in example: `AcknowledgeAlarmFunctionHandler`

```java
@Component
public class AcknowledgeAlarmFunctionHandler implements FunctionHandler {
    @Override
    public boolean supports(String objectPath, String functionName) {
        if (!"acknowledgeAlarm".equals(functionName)) return false;
        PlatformObject node = objectManager.tree().findByPath(objectPath).orElse(null);
        return node != null && node.functions().containsKey(functionName);
    }

    @Override
    public DataRecord invoke(String objectPath, String functionName, DataRecord input) {
        objectManager.setVariableValue(objectPath, "alarmAcknowledged", ...);
        return DataRecord.single(RESULT_SCHEMA, Map.of("success", true, "message", "Alarm acknowledged"));
    }
}
```

Other built-ins in the same package: `DataSourceFunctionHandler`, `ExpressionFunctionHandler`, `ScriptFunctionHandler`, `MqttGatewayFunctionHandler`, `ObjectQueryFunctionHandler`, `PulseVariableFunctionHandler`, `VirtualLabFunctionHandler`, plus `application/function/ApplicationFunctionHandler` for deployed bundle functions.

Application/script functions on a SINGLETON hub usually go through the **deployed** path (`ApplicationFunctionStore` + `ApplicationFunctionHandler`), not a new `FunctionHandler` bean. Add a `FunctionHandler` bean only for platform-intrinsic function names that must exist without a bundle deploy.

---

## SIM_MODEL suggested checklist (copy order)

1. `ObjectType.SIM_MODELS` + `SIM_MODEL` in `ispf-core`.
2. Bootstrap folder `root.platform.sim-models` + descriptions + sort order + `SystemObjectTypeResolver`.
3. `"sim-model-v1"` in `SystemIntrinsicBlueprints` + `BlueprintBootstrap.buildSimModelModel()` + `SystemObjectStructureService.ensureSimModelStructure`.
4. `SimModelService` (MimicService shape) + optional `ObjectVariableConstraint` on the document variable.
5. `SimModelController` under `/api/v1/sim-models` **or** rely on objects API + variable PUT.
6. Bundle: either `objects[]` + templateId, or a dedicated `simModels[]` like `workflows[]`.
7. Web console: `types.ts`, `systemFolderConfig.ts`, `createObjectMode.ts`, `EditorWorkspace` panel, icons, i18n.
8. Optional: separate Gradle module only if runtime isolation is required (follow workflow SPI).
9. Optional: `PlatformJobService.TYPE_SIM_RUN` + worker branch + Flyway `V105__…` if runs are async/clustered.
10. Tests: mirror `MimicService*Test` / `MimicController*Test` / bundle deploy tests.

Human-facing SCADA context for MIMIC: `docs/en/scada.md`, `docs/en/scada-mimic.md`. Workflows: `docs/en/workflows.md`. Object model overview: `docs/en/object-model.md`.
