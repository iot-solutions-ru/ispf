package com.ispf.server.application.api;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.ispf.core.model.DataSchema;
import com.ispf.server.application.binding.ApplicationSqlBindingService;
import com.ispf.server.application.bundle.ApplicationBundleDeployService;
import com.ispf.server.application.bundle.ApplicationBundlePullFromTreeService;
import com.ispf.server.application.bundle.ApplicationBundlePullFromTreeService.PullFromTreeOptions;
import com.ispf.server.application.bundle.BundleChangeAudit;
import com.ispf.server.application.data.ApplicationDataService;
import com.ispf.server.application.data.ApplicationSchemaSupport;
import com.ispf.server.application.git.ApplicationGitService;
import com.ispf.server.application.git.ApplicationGitService.GitBindingRequest;
import com.ispf.server.application.git.ApplicationGitService.PullRequest;
import com.ispf.server.application.git.ApplicationGitService.PushPrRequest;
import com.ispf.server.application.function.ApplicationFunctionHandler;
import com.ispf.server.application.function.ApplicationFunctionStore;
import com.ispf.server.application.report.ApplicationReportService;
import com.ispf.server.report.ReportExportFormat;
import com.ispf.server.report.ReportService;
import com.ispf.server.application.tree.ApplicationObjectTreeService;
import com.ispf.server.application.bundle.BundleDependencyException;
import com.ispf.server.application.catalog.ApplicationEventCatalogService;
import com.ispf.server.application.bundle.BundleManifestValidator;
import com.ispf.server.application.bundle.BundleValidationResult;
import com.ispf.server.function.FunctionDeployAuthzService;
import com.ispf.server.license.CommercialBundleLicenseVerifier;
import com.ispf.server.license.CommercialLicenseException;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.tenant.TenantLocalDataAccessGuard;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/applications")
public class ApplicationController {

    private final ApplicationDataService dataService;
    private final ApplicationFunctionStore functionStore;
    private final ApplicationBundleDeployService bundleDeployService;
    private final ApplicationBundlePullFromTreeService bundlePullFromTreeService;
    private final ApplicationSqlBindingService sqlBindingService;
    private final ApplicationReportService reportService;
    private final ApplicationObjectTreeService objectTreeService;
    private final ApplicationEventCatalogService eventCatalogService;
    private final BundleManifestValidator bundleManifestValidator;
    private final ObjectMapper objectMapper;
    private final CommercialBundleLicenseVerifier licenseVerifier;
    private final ObjectAccessService objectAccessService;
    private final ApplicationGitService applicationGitService;
    private final TenantLocalDataAccessGuard tenantLocalDataAccessGuard;
    private final BundleChangeAudit changeAudit;
    private FunctionDeployAuthzService functionDeployAuthzService;

    public ApplicationController(
            ApplicationDataService dataService,
            ApplicationFunctionStore functionStore,
            ApplicationBundleDeployService bundleDeployService,
            ApplicationBundlePullFromTreeService bundlePullFromTreeService,
            ApplicationSqlBindingService sqlBindingService,
            ApplicationReportService reportService,
            ApplicationObjectTreeService objectTreeService,
            ApplicationEventCatalogService eventCatalogService,
            BundleManifestValidator bundleManifestValidator,
            ObjectMapper objectMapper,
            CommercialBundleLicenseVerifier licenseVerifier,
            ObjectAccessService objectAccessService,
            ApplicationGitService applicationGitService,
            TenantLocalDataAccessGuard tenantLocalDataAccessGuard,
            BundleChangeAudit changeAudit
    ) {
        this.dataService = dataService;
        this.functionStore = functionStore;
        this.bundleDeployService = bundleDeployService;
        this.bundlePullFromTreeService = bundlePullFromTreeService;
        this.sqlBindingService = sqlBindingService;
        this.reportService = reportService;
        this.objectTreeService = objectTreeService;
        this.eventCatalogService = eventCatalogService;
        this.bundleManifestValidator = bundleManifestValidator;
        this.objectMapper = objectMapper;
        this.licenseVerifier = licenseVerifier;
        this.objectAccessService = objectAccessService;
        this.applicationGitService = applicationGitService;
        this.tenantLocalDataAccessGuard = tenantLocalDataAccessGuard;
        this.changeAudit = changeAudit;
    }

    @Autowired(required = false)
    void setFunctionDeployAuthzService(FunctionDeployAuthzService functionDeployAuthzService) {
        this.functionDeployAuthzService = functionDeployAuthzService;
    }

    /**
     * Applications, their schemas and their SQL belong to the platform, not to a tenant, so tenant
     * accounts cannot manage or run them through this API.
     */
    @ModelAttribute
    void requirePlatformCaller(Authentication authentication) {
        if (tenantLocalDataAccessGuard.isTenantCaller(authentication)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN,
                    "Applications are managed by platform accounts; tenant accounts cannot use this API"
            );
        }
    }

    @GetMapping("/{appId}/git")
    public Map<String, Object> getGitBinding(@PathVariable String appId) {
        return applicationGitService.getBinding(appId);
    }

    @PutMapping("/{appId}/git")
    public Map<String, Object> putGitBinding(
            @PathVariable String appId,
            @RequestBody GitBindingRequest request
    ) {
        return applicationGitService.upsertBinding(appId, request);
    }

    @DeleteMapping("/{appId}/git")
    public Map<String, Object> deleteGitBinding(@PathVariable String appId) {
        return applicationGitService.disconnect(appId);
    }

    @GetMapping("/{appId}/git/status")
    public Map<String, Object> gitStatus(@PathVariable String appId) {
        return applicationGitService.status(appId);
    }

    @PostMapping("/{appId}/git/pull")
    public Map<String, Object> pullGitRelease(
            @PathVariable String appId,
            @RequestBody(required = false) PullRequest request
    ) {
        try {
            return applicationGitService.pullRelease(appId, request);
        } catch (CommercialLicenseException ex) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, ex.getMessage(), ex);
        } catch (BundleDependencyException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @PostMapping("/{appId}/git/push-pr")
    public Map<String, Object> pushGitPullRequest(
            @PathVariable String appId,
            @RequestBody(required = false) PushPrRequest request
    ) {
        try {
            return applicationGitService.pushTreePullRequest(appId, request);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @PostMapping("/{appId}/deploy")
    public ResponseEntity<Map<String, Object>> deployBundle(
            @PathVariable String appId,
            @RequestBody JsonNode body,
            @RequestParam(defaultValue = "false") boolean strict,
            @RequestParam(defaultValue = "true") boolean runTests,
            @RequestParam(defaultValue = "false") boolean withSeeds
    ) {
        try {
            return changeAudit.record(
                    auditedDeployChange(appId, body).withSource("api.applications.deploy"),
                    () -> validateAndDeploy(appId, body, strict, runTests, withSeeds)
            );
        } catch (CommercialLicenseException ex) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, ex.getMessage(), ex);
        } catch (BundleDependencyException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    private ResponseEntity<Map<String, Object>> validateAndDeploy(
            String appId,
            JsonNode body,
            boolean strict,
            boolean runTests,
            boolean withSeeds
    ) {
        // Verify license on the raw JSON map (same shape as tools/license-builder/sign-bundle.py).
        // Hashing the typed BundleManifest DTO drops unknown nested fields and breaks contentSha256.
        @SuppressWarnings("unchecked")
        Map<String, Object> raw = objectMapper.convertValue(body, Map.class);
        licenseVerifier.verifyOrWarn(appId, raw, false);
        ApplicationBundleDeployService.BundleManifest manifest =
                objectMapper.convertValue(body, ApplicationBundleDeployService.BundleManifest.class);
        // Structural validation always runs. Blank displayName/schemaName use the same
        // defaults as register(), so an incremental deploy of an existing app still applies.
        // License stays on the raw map above: the typed DTO must not be hashed again.
        // ADR-0060: default stays authoring (LOGIC_HOST_DEVICE is WARNING).
        // ?strict=true promotes ship-canon codes to ERROR.
        BundleValidationResult validation = bundleManifestValidator.validate(
                appId, withRegistrationDefaults(appId, manifest), strict, false);
        if (BundleValidationResult.ERROR.equals(validation.status())) {
            Map<String, Object> blocked = new LinkedHashMap<>(validation.toMap());
            blocked.put("shipCanon", strict);
            blocked.put("deployed", false);
            return ResponseEntity.badRequest().body(blocked);
        }
        return ResponseEntity.ok(bundleDeployService.deploy(
                appId, manifest, false, false, runTests, withSeeds, readSeeds(body)));
    }

    /** Manifest for the audit diff; a body that does not parse is still audited by version. */
    private BundleChangeAudit.Change auditedDeployChange(String appId, JsonNode body) {
        try {
            return BundleChangeAudit.Change.of(
                    BundleChangeAudit.ACTION_DEPLOY,
                    appId,
                    objectMapper.convertValue(body, ApplicationBundleDeployService.BundleManifest.class)
            );
        } catch (RuntimeException ex) {
            String version = body != null && body.hasNonNull("version") ? body.get("version").asText() : null;
            return BundleChangeAudit.Change.of(BundleChangeAudit.ACTION_DEPLOY, appId, version);
        }
    }

    @GetMapping("/{appId}/events")
    public List<Map<String, Object>> listEventCatalog(@PathVariable String appId) {
        return eventCatalogService.listEvents(appId);
    }

    @GetMapping("/{appId}/deploy/history")
    public List<Map<String, Object>> deployHistory(@PathVariable String appId) {
        return bundleDeployService.deployHistory(appId);
    }

    @GetMapping("/{appId}/export")
    public Map<String, Object> exportBundle(
            @PathVariable String appId,
            @RequestParam(required = false) String version,
            @RequestParam(defaultValue = "false") boolean canonical
    ) {
        try {
            return bundleDeployService.exportActiveBundle(appId, version, canonical);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage(), ex);
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, ex.getMessage(), ex);
        }
    }

    @PostMapping("/{appId}/bundle/validate")
    public Map<String, Object> validateBundle(
            @PathVariable String appId,
            @RequestBody ApplicationBundleDeployService.BundleManifest manifest,
            @RequestParam(defaultValue = "false") boolean dryRun,
            @RequestParam(defaultValue = "false") boolean strict
    ) {
        BundleValidationResult result = dryRun
                ? bundleManifestValidator.dryRun(appId, manifest)
                : bundleManifestValidator.validate(appId, manifest, strict);
        if (dryRun && strict) {
            result = BundleManifestValidator.promoteShipCanon(result);
        }
        return result.toMap();
    }

    @PostMapping("/{appId}/bundle/pull-from-tree")
    public Map<String, Object> pullBundleFromTree(
            @PathVariable String appId,
            @RequestBody(required = false) PullFromTreeRequest request
    ) {
        try {
            PullFromTreeOptions options = request != null
                    ? new PullFromTreeOptions(
                            request.sections(),
                            request.paths(),
                            request.mergeActive() == null || request.mergeActive())
                    : PullFromTreeOptions.defaults();
            return bundlePullFromTreeService.pullFromTree(appId, options);
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @PostMapping("/{appId}/deploy/rollback")
    public Map<String, Object> rollbackBundle(
            @PathVariable String appId,
            @RequestBody RollbackBundleRequest request
    ) throws Exception {
        try {
            return bundleDeployService.rollback(appId, request.version());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @PostMapping("/{appId}/bundle-objects/create")
    public Map<String, Object> createBundleObjects(@PathVariable String appId) {
        try {
            return bundleDeployService.createBundleObjects(appId);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @PostMapping("/{appId}/bundle-objects/update")
    public Map<String, Object> updateBundleObjects(@PathVariable String appId) {
        try {
            return bundleDeployService.updateBundleObjects(appId);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @PostMapping("/{appId}/bundle-objects/delete")
    public Map<String, Object> deleteBundleObjects(@PathVariable String appId) throws Exception {
        try {
            return bundleDeployService.removeBundleObjects(appId);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @GetMapping("/{appId}/operator-manifest")
    public Map<String, Object> operatorManifest(@PathVariable String appId) throws Exception {
        try {
            return bundleDeployService.operatorManifest(appId);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage(), ex);
        }
    }

    @GetMapping("/{appId}/operator-ui")
    public Map<String, Object> operatorUi(@PathVariable String appId) throws Exception {
        return loadOperatorUi(appId);
    }

    /** Alias for environments where legacy security rules block paths containing "operator". */
    @GetMapping("/{appId}/hmi-ui")
    public Map<String, Object> hmiUi(@PathVariable String appId) throws Exception {
        return loadOperatorUi(appId);
    }

    private Map<String, Object> loadOperatorUi(String appId) throws Exception {
        try {
            return bundleDeployService.operatorUi(appId);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage(), ex);
        }
    }

    @PostMapping
    public Map<String, Object> register(@RequestBody RegisterApplicationRequest request) {
        return dataService.register(
                request.appId(),
                request.displayName(),
                request.tablePrefix(),
                request.schemaName()
        );
    }

    @PostMapping("/{appId}/data/migrate")
    public Map<String, Object> migrate(
            @PathVariable String appId,
            @RequestBody MigrateRequest request
    ) {
        List<ApplicationDataService.MigrationScript> scripts = request.scripts().stream()
                .map(script -> new ApplicationDataService.MigrationScript(script.id(), script.sql()))
                .toList();
        return dataService.migrate(appId, request.version(), scripts);
    }

    @GetMapping("/{appId}/data/status")
    public Map<String, Object> status(@PathVariable String appId) {
        return dataService.status(appId);
    }

    @PostMapping("/{appId}/data/seed")
    public Map<String, Object> seed(
            @PathVariable String appId,
            @RequestBody SeedRequest request
    ) {
        return dataService.seed(appId, request.profile());
    }

    @GetMapping("/{appId}/functions")
    public List<Map<String, Object>> listFunctionVersions(
            @PathVariable String appId,
            @RequestParam String objectPath,
            @RequestParam String functionName
    ) {
        return functionStore.listVersions(appId, objectPath, functionName);
    }

    @PostMapping("/{appId}/functions/rollback")
    public Map<String, Object> rollbackFunction(
            @PathVariable String appId,
            @RequestBody RollbackFunctionRequest request,
            Authentication authentication
    ) {
        if (functionDeployAuthzService != null) {
            functionDeployAuthzService.assertCanRollbackFunction(
                    appId,
                    request.objectPath(),
                    request.functionName(),
                    request.version(),
                    authentication
            );
        }
        functionStore.activateVersion(appId, request.objectPath(), request.functionName(), request.version());
        return Map.of(
                "appId", appId,
                "objectPath", request.objectPath(),
                "functionName", request.functionName(),
                "version", request.version(),
                "status", "active"
        );
    }

    @GetMapping("/{appId}/bindings")
    public List<Map<String, Object>> listBindings(@PathVariable String appId) {
        return sqlBindingService.list(appId);
    }

    @PostMapping("/{appId}/bindings/deploy")
    public Map<String, Object> deployBinding(
            @PathVariable String appId,
            @RequestBody DeploySqlBindingRequest request
    ) {
        sqlBindingService.deploy(appId, new ApplicationSqlBindingService.DeploySqlBindingRequest(
                request.objectPath(),
                request.variable(),
                request.query(),
                request.refresh(),
                request.refreshIntervalMs(),
                request.valueField(),
                request.triggerObjectPath(),
                request.triggerFunctionName(),
                request.enabled()
        ));
        objectTreeService.syncApplication(appId);
        return Map.of(
                "appId", appId,
                "objectPath", request.objectPath(),
                "variable", request.variable(),
                "status", "deployed"
        );
    }

    @PostMapping("/{appId}/bindings/refresh")
    public Map<String, Object> refreshBinding(
            @PathVariable String appId,
            @RequestBody RefreshBindingRequest request
    ) {
        return sqlBindingService.refresh(appId, request.objectPath(), request.variable());
    }

    @GetMapping("/{appId}/reports")
    public List<Map<String, Object>> listReports(@PathVariable String appId) {
        return reportService.list(appId);
    }

    @PostMapping("/{appId}/reports/deploy")
    public Map<String, Object> deployReport(
            @PathVariable String appId,
            @RequestBody DeployReportRequest request
    ) {
        try {
            reportService.deploy(appId, toDeployReportRequest(request));
            objectTreeService.syncApplication(appId);
            return Map.of("appId", appId, "reportId", request.reportId(), "status", "deployed");
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @PostMapping("/{appId}/reports/{reportId}/run")
    public Map<String, Object> runReport(
            @PathVariable String appId,
            @PathVariable String reportId,
            @RequestBody(required = false) RunReportRequest request,
            Authentication authentication
    ) {
        String reportPath = ReportService.reportPath(reportId);
        objectAccessService.requireRead(reportPath, authentication);
        Map<String, Object> parameters = request != null && request.parameters() != null
                ? request.parameters()
                : Map.of();
        return VariableAclRequestContext.callAsMember(
                authentication,
                () -> reportService.run(appId, reportId, parameters)
        );
    }

    @GetMapping("/{appId}/reports/{reportId}/export")
    public ResponseEntity<byte[]> exportReport(
            @PathVariable String appId,
            @PathVariable String reportId,
            @RequestParam(defaultValue = "csv") String format,
            @RequestParam Map<String, String> queryParams,
            Authentication authentication
    ) {
        String reportPath = ReportService.reportPath(reportId);
        objectAccessService.requireRead(reportPath, authentication);
        Map<String, Object> parameters = new LinkedHashMap<>(queryParams);
        parameters.remove("format");
        ReportExportFormat exportFormat = ReportExportFormat.parse(format);
        var exported = VariableAclRequestContext.callAsMember(
                authentication,
                () -> reportService.export(appId, reportId, exportFormat, parameters)
        );
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + exported.filename() + "\"")
                .contentType(org.springframework.http.MediaType.parseMediaType(exported.contentType()))
                .body(exported.content());
    }

    @PostMapping("/{appId}/functions/deploy")
    public Map<String, Object> deployFunction(
            @PathVariable String appId,
            @RequestBody DeployFunctionRequest request,
            Authentication authentication
    ) throws Exception {
        boolean requestedRunAs = request.descriptor() != null && Boolean.TRUE.equals(request.descriptor().runAs());
        if (functionDeployAuthzService != null) {
            functionDeployAuthzService.assertCanDeploySingleFunction(
                    request.objectPath(),
                    request.functionName(),
                    requestedRunAs,
                    request.source() != null ? request.source().type() : null,
                    request.source() != null ? request.source().body() : null,
                    authentication
            );
        }
        String version = request.version() != null ? request.version() : "1";
        String inputSchemaJson = objectMapper.writeValueAsString(request.descriptor().inputSchema());
        String outputSchemaJson = objectMapper.writeValueAsString(request.descriptor().outputSchema());
        return deployFunctionRecord(appId, request, version, inputSchemaJson, outputSchemaJson, authentication);
    }

    private ApplicationFunctionHandler.DeployedFunction toDeployedFunction(
            String appId,
            DeployFunctionRequest request,
            String version,
            String inputSchemaJson,
            String outputSchemaJson,
            Authentication authentication
    ) {
        boolean requestedRunAs = request.descriptor() != null && Boolean.TRUE.equals(request.descriptor().runAs());
        String owner = functionDeployAuthzService != null
                ? functionDeployAuthzService.resolveEffectiveDeployOwner(authentication, requestedRunAs)
                : (requestedRunAs ? com.ispf.server.spi.AuthorInvocationScope.SYSTEM_OWNER : null);
        boolean effectiveRunAs = functionDeployAuthzService != null
                ? functionDeployAuthzService.resolveEffectiveDeployRunAs(authentication, requestedRunAs)
                : requestedRunAs;
        return new ApplicationFunctionHandler.DeployedFunction(
                UUID.randomUUID(),
                appId,
                request.objectPath(),
                request.functionName(),
                version,
                request.source().type(),
                request.source().body(),
                inputSchemaJson,
                outputSchemaJson,
                owner,
                effectiveRunAs
        );
    }

    private Map<String, Object> deployFunctionRecord(
            String appId,
            DeployFunctionRequest request,
            String version,
            String inputSchemaJson,
            String outputSchemaJson,
            Authentication authentication
    ) {
        try {
            functionStore.deploy(toDeployedFunction(
                    appId, request, version, inputSchemaJson, outputSchemaJson, authentication));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        } catch (RuntimeException ex) {
            if (ex.getCause() instanceof IllegalArgumentException cause) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, cause.getMessage(), cause);
            }
            throw ex;
        }
        objectTreeService.syncApplication(appId);
        return Map.of(
                "appId", appId,
                "objectPath", request.objectPath(),
                "functionName", request.functionName(),
                "version", version,
                "status", "deployed"
        );
    }

    /**
     * Validation copy only. Deploy still receives the caller's manifest, and {@code register()}
     * applies the same defaults when the fields are blank.
     */
    private ApplicationBundleDeployService.BundleManifest withRegistrationDefaults(
            String appId,
            ApplicationBundleDeployService.BundleManifest manifest
    ) {
        boolean nameBlank = manifest.displayName() == null || manifest.displayName().isBlank();
        boolean schemaBlank = manifest.schemaName() == null || manifest.schemaName().isBlank();
        if (!nameBlank && !schemaBlank) {
            return manifest;
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> copy = objectMapper.convertValue(manifest, Map.class);
        if (nameBlank) {
            copy.put("displayName", appId);
        }
        if (schemaBlank) {
            copy.put("schemaName", ApplicationSchemaSupport.defaultSchemaName(appId));
        }
        return objectMapper.convertValue(copy, ApplicationBundleDeployService.BundleManifest.class);
    }

    private static List<ApplicationBundleDeployService.BundleSeed> readSeeds(JsonNode body) {
        if (body == null || !body.has("seeds") || !body.get("seeds").isArray()) {
            return List.of();
        }
        List<ApplicationBundleDeployService.BundleSeed> seeds = new java.util.ArrayList<>();
        for (JsonNode seed : body.get("seeds")) {
            String profile = seed.path("profile").isMissingNode() || seed.path("profile").isNull()
                    ? null
                    : seed.path("profile").asText();
            seeds.add(new ApplicationBundleDeployService.BundleSeed(
                    seed.path("id").asText(),
                    profile,
                    seed.path("sql").asText()
            ));
        }
        return seeds;
    }

    public record RegisterApplicationRequest(
            String appId,
            String displayName,
            String tablePrefix,
            String schemaName
    ) {
    }

    public record SeedRequest(String profile) {
    }

    public record MigrateRequest(String version, List<MigrationScriptDto> scripts) {
    }

    public record MigrationScriptDto(String id, String sql) {
    }

    public record DeployFunctionRequest(
            String objectPath,
            String functionName,
            String version,
            FunctionDescriptorDto descriptor,
            FunctionSourceDto source
    ) {
    }

    public record FunctionDescriptorDto(
            DataSchema inputSchema,
            DataSchema outputSchema,
            Boolean runAs,
            List<String> invokeRoles
    ) {
        public FunctionDescriptorDto(DataSchema inputSchema, DataSchema outputSchema) {
            this(inputSchema, outputSchema, null, null);
        }
    }

    public record FunctionSourceDto(String type, String body) {
    }

    public record RollbackFunctionRequest(String objectPath, String functionName, String version) {
    }

    public record DeploySqlBindingRequest(
            String objectPath,
            String variable,
            String query,
            String refresh,
            Long refreshIntervalMs,
            String valueField,
            String triggerObjectPath,
            String triggerFunctionName,
            Boolean enabled
    ) {
    }

    public record RefreshBindingRequest(String objectPath, String variable) {
    }

    public record RollbackBundleRequest(String version) {
    }

    public record PullFromTreeRequest(
            List<String> sections,
            List<String> paths,
            Boolean mergeActive
    ) {
    }

    public record ReportColumnDto(String field, String label) {
    }

    public record DeployReportRequest(
            String reportId,
            String title,
            String description,
            String reportType,
            String devicePathPattern,
            String variableName,
            String query,
            List<String> parameters,
            List<ReportColumnDto> columns,
            Integer maxRows
    ) {
    }

    public record RunReportRequest(Map<String, Object> parameters) {
    }

    private static ApplicationReportService.DeployReportRequest toDeployReportRequest(
            DeployReportRequest request
    ) {
        List<ApplicationReportService.ReportColumn> columns = request.columns() == null
                ? List.of()
                : request.columns().stream()
                        .map(col -> new ApplicationReportService.ReportColumn(col.field(), col.label()))
                        .toList();
        return new ApplicationReportService.DeployReportRequest(
                request.reportId(),
                request.title(),
                request.description(),
                request.reportType(),
                request.devicePathPattern(),
                request.variableName(),
                request.query(),
                request.parameters(),
                columns,
                request.maxRows()
        );
    }
}
