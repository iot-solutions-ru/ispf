package com.ispf.server.api;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.RunControl;
import com.ispf.plugin.sim.io.TabularSources;
import com.ispf.plugin.sim.io.TabularTable;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.plugin.sim.experiment.CalibrationApi;
import com.ispf.plugin.sim.sd.SdCalibration;
import com.ispf.server.sim.SimExperimentDesignService;
import com.ispf.server.sim.SimExperimentService;
import com.ispf.server.sim.SimModelService;
import com.ispf.server.sim.SimRunAccessGuard;
import com.ispf.server.sim.SimRunSessionRegistry;
import com.ispf.server.sim.SimTwinBindingService;
import com.ispf.server.sim.SimTwinService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/sim")
public class SimController {

    /** One calendar year. Longer single replications are rejected so one request cannot pin a worker. */
    static final double MAX_HORIZON_MINUTES = 366d * 24d * 60d;

    private final SimModelService modelService;
    private final SimExperimentService experimentService;
    private final SimExperimentDesignService experimentDesignService;
    private final SimTwinService twinService;
    private final SimTwinBindingService twinBindingService;
    private final ObjectAccessService objectAccessService;
    private final SimRunSessionRegistry sessionRegistry;
    private final SimRunAccessGuard runAccessGuard;

    public SimController(
            SimModelService modelService,
            SimExperimentService experimentService,
            SimExperimentDesignService experimentDesignService,
            SimTwinService twinService,
            SimTwinBindingService twinBindingService,
            ObjectAccessService objectAccessService,
            SimRunSessionRegistry sessionRegistry,
            SimRunAccessGuard runAccessGuard
    ) {
        this.modelService = modelService;
        this.experimentService = experimentService;
        this.experimentDesignService = experimentDesignService;
        this.twinService = twinService;
        this.twinBindingService = twinBindingService;
        this.objectAccessService = objectAccessService;
        this.sessionRegistry = sessionRegistry;
        this.runAccessGuard = runAccessGuard;
    }

    @PostMapping("/models")
    public Map<String, Object> createModel(
            @RequestBody CreateModelRequest request,
            Authentication authentication
    ) {
        String parent = request.parentPath() != null && !request.parentPath().isBlank()
                ? request.parentPath()
                : SimModelService.SIM_MODELS_ROOT;
        String canonicalParent = canonicalPath(parent, authentication);
        requireScope(canonicalParent, authentication);
        objectAccessService.requireWrite(canonicalParent, authentication);
        String path = VariableAclRequestContext.callAsMember(
                authentication,
                () -> modelService.createModel(
                        canonicalParent, request.name(), request.displayName(), request.document())
        );
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("path", path);
        return out;
    }

    @GetMapping("/models/by-path")
    public Map<String, Object> getModel(@RequestParam String path, Authentication authentication) {
        String canonical = canonicalPath(path, authentication);
        requireScope(canonical, authentication);
        objectAccessService.requireRead(canonical, authentication);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("path", runAccessGuard.toVirtualPath(canonical, authentication));
        out.put("document", modelService.getModelDocument(canonical));
        return out;
    }

    @PutMapping("/models/by-path")
    public Map<String, Object> saveModel(
            @RequestParam String path,
            @RequestBody Map<String, Object> document,
            Authentication authentication
    ) {
        String canonical = canonicalPath(path, authentication);
        requireScope(canonical, authentication);
        objectAccessService.requireWrite(canonical, authentication);
        return VariableAclRequestContext.callAsMember(
                authentication,
                () -> modelService.saveModelDocument(canonical, document)
        );
    }

    @PostMapping("/models/validate")
    public Map<String, Object> validate(@RequestBody Map<String, Object> document) {
        // Stateless document check — no tree path involved.
        return modelService.validate(document);
    }

    @PostMapping("/models/compile")
    public Map<String, Object> compile(@RequestBody CompileRequest request, Authentication authentication) {
        CompiledSimModel compiled;
        if (request.path() != null && !request.path().isBlank()) {
            String canonical = canonicalPath(request.path(), authentication);
            requireScope(canonical, authentication);
            objectAccessService.requireRead(canonical, authentication);
            compiled = modelService.compilePath(canonical);
        } else {
            compiled = modelService.compileDocument(request.document());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", compiled.id());
        out.put("version", compiled.version());
        out.put("modelSha256", compiled.modelSha256());
        out.put("horizonTicks", compiled.horizonTicks());
        out.put("blockCount", compiled.blocks().size());
        return out;
    }

    @PostMapping("/experiments/monte-carlo")
    public Map<String, Object> startMonteCarlo(
            @RequestBody MonteCarloExperimentRequest request,
            Authentication authentication
    ) {
        String modelPath = requireModelPath(request.modelPath());
        String canonical = canonicalPath(modelPath, authentication);
        requireScope(canonical, authentication);
        objectAccessService.requireWrite(canonical, authentication);
        String user = authentication != null ? authentication.getName() : "anonymous";
        try {
            return experimentDesignService.queueMonteCarlo(
                    canonical,
                    new SimExperimentDesignService.MonteCarloDesignRequest(
                            request.name(),
                            request.baseParams(),
                            request.params(),
                            request.baseSeed(),
                            request.seedPolicy(),
                            request.stopRule(),
                            request.primaryKpi(),
                            request.ciHalfWidthTarget(),
                            request.minReplications(),
                            request.maxReplications(),
                            request.kpiNames(),
                            request.useParallel()
                    ),
                    user
            );
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @PostMapping("/experiments/sensitivity")
    public Map<String, Object> startSensitivity(
            @RequestBody SensitivityExperimentRequest request,
            Authentication authentication
    ) {
        String modelPath = requireModelPath(request.modelPath());
        String canonical = canonicalPath(modelPath, authentication);
        requireScope(canonical, authentication);
        objectAccessService.requireWrite(canonical, authentication);
        String user = authentication != null ? authentication.getName() : "anonymous";
        try {
            return experimentDesignService.queueSensitivity(
                    canonical,
                    new SimExperimentDesignService.SensitivityDesignRequest(
                            request.name(),
                            request.baseParams(),
                            request.baseSeed(),
                            request.seedPolicy(),
                            request.replicationsPerLevel(),
                            request.kpiNames(),
                            request.factors() == null ? List.of() : request.factors().stream()
                                    .map(f -> new SimExperimentDesignService.FactorLevels(f.parameterName(), f.levels()))
                                    .toList(),
                            request.useParallel()
                    ),
                    user
            );
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @PostMapping("/experiments/crn-compare")
    public Map<String, Object> startCrnCompare(
            @RequestBody CrnCompareExperimentRequest request,
            Authentication authentication
    ) {
        String modelPath = requireModelPath(request.modelPath());
        String canonical = canonicalPath(modelPath, authentication);
        requireScope(canonical, authentication);
        objectAccessService.requireWrite(canonical, authentication);
        String user = authentication != null ? authentication.getName() : "anonymous";
        try {
            return experimentDesignService.queueCrnCompare(
                    canonical,
                    new SimExperimentDesignService.CrnCompareDesignRequest(
                            request.name(),
                            request.baseParams(),
                            request.paramsA(),
                            request.paramsB(),
                            request.baseSeed(),
                            request.primaryKpi(),
                            request.replications(),
                            request.kpiNames(),
                            request.useParallel()
                    ),
                    user
            );
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @GetMapping("/experiments/{experimentId}")
    public Map<String, Object> getExperiment(
            @PathVariable UUID experimentId,
            Authentication authentication
    ) {
        Map<String, Object> row;
        try {
            row = experimentDesignService.getExperiment(experimentId);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, ex.getMessage(), ex);
        }
        String modelPath = String.valueOf(row.get("model_path"));
        String canonical = canonicalPath(modelPath, authentication);
        requireScope(canonical, authentication);
        objectAccessService.requireRead(canonical, authentication);
        return row;
    }

    @PostMapping("/experiments/optimizer/plan")
    public Map<String, Object> optimizerPlan(
            @RequestBody Map<String, Object> body,
            Authentication authentication
    ) {
        String modelPath = requireModelPath(body != null ? stringOrNull(body.get("modelPath")) : null);
        String canonical = canonicalPath(modelPath, authentication);
        requireScope(canonical, authentication);
        objectAccessService.requireWrite(canonical, authentication);
        String user = authentication != null ? authentication.getName() : "anonymous";
        try {
            // Enqueue only — long GRID/GA/CMA-ES runs use sim_experiment cancel/heartbeat like MC/CRN.
            return experimentDesignService.queueOptimizer(
                    canonical,
                    body != null ? body : Map.of(),
                    user
            );
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @PostMapping("/experiments/calibration")
    public Map<String, Object> calibration(
            @RequestBody Map<String, Object> body,
            Authentication authentication
    ) {
        // Monte-carlo ACL when modelPath is present; synthetic-only calibration still requires a real principal.
        Object rawPath = body != null ? body.get("modelPath") : null;
        if (rawPath instanceof String modelPath && !modelPath.isBlank()) {
            String canonical = canonicalPath(modelPath, authentication);
            requireScope(canonical, authentication);
            objectAccessService.requireWrite(canonical, authentication);
        } else if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "authentication required");
        }
        try {
            return CalibrationApi.submitCalibration(body);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    /**
     * Optional <em>demo</em> façade for E6 SD trajectory LSQ ({@code SdCalibration}): fits only
     * {@code dP/dt = k·P} with hard sync caps. Distinct from distribution MLE {@link #calibration}.
     * Auth required. {@code modelPath} is rejected (400) — not a full-model calibrator.
     * Body: {@code series[{t,y}]}, optional single {@code params:[{name:k,…}]}, {@code initialLevel},
     * {@code stepMinutes} (≥ 1e-3).
     */
    @PostMapping("/experiments/sd-calibration")
    public Map<String, Object> sdCalibration(
            @RequestBody Map<String, Object> body,
            Authentication authentication
    ) {
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "authentication required");
        }
        try {
            return SdCalibration.submit(body != null ? body : Map.of());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    /**
     * Resolve live params/init from the object tree via model {@code bindings}.
     * Body: {@code modelPath} (required); optional {@code document}; optional object-tree
     * {@code snapshot} as a thin import into tree variables (never a parallel engine channel).
     */
    @PostMapping("/twin/map")
    public Map<String, Object> twinMapLiveState(
            @RequestBody Map<String, Object> body,
            Authentication authentication
    ) {
        Map<String, Object> canonical = canonicalizeModelPath(body != null ? body : Map.of(), authentication);
        Object pathObj = canonical.get("modelPath");
        if (pathObj == null || String.valueOf(pathObj).isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "modelPath is required");
        }
        String modelPath = String.valueOf(pathObj);
        requireScope(modelPath, authentication);
        boolean importRequested = canonical.get("import") instanceof Boolean b && b
                || canonical.get("import") != null
                && "true".equalsIgnoreCase(String.valueOf(canonical.get("import")).trim());
        if (importRequested || canonical.get("snapshot") instanceof Map<?, ?>) {
            // Thin import writes tree variables — require write on the model; per-path checks in service.
            objectAccessService.requireWrite(modelPath, authentication);
        } else {
            objectAccessService.requireRead(modelPath, authentication);
        }
        try {
            return VariableAclRequestContext.callAsMember(
                    authentication,
                    () -> twinService.mapLiveState(canonical)
            );
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            if (ex.getCause() instanceof ResponseStatusException rse) {
                throw rse;
            }
            throw ex;
        }
    }

    /**
     * Preview resolved {@code bindings} / {@code population} against the live object tree.
     * Body: {@code modelPath} and optional {@code document} override.
     */
    @PostMapping("/twin/bind-preview")
    @SuppressWarnings("unchecked")
    public Map<String, Object> twinBindPreview(
            @RequestBody Map<String, Object> body,
            Authentication authentication
    ) {
        Map<String, Object> canonical = canonicalizeModelPath(body != null ? body : Map.of(), authentication);
        Object pathObj = canonical.get("modelPath");
        if (pathObj == null || String.valueOf(pathObj).isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "modelPath is required");
        }
        String modelPath = String.valueOf(pathObj);
        requireScope(modelPath, authentication);
        objectAccessService.requireRead(modelPath, authentication);
        try {
            return VariableAclRequestContext.callAsMember(authentication, () -> {
                Map<String, Object> document = canonical.get("document") instanceof Map<?, ?> m
                        ? (Map<String, Object>) m
                        : modelService.getModelDocument(modelPath);
                return twinBindingService.preview(document, modelPath);
            });
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    /**
     * Run a rolling-horizon schedule (per-window duration + optional warm-start).
     * Live inputs come from tree bindings on {@code modelPath} (required). Body: {@code plan};
     * optional {@code document}, {@code warmStart}, {@code preferLive} / {@code warmStartCollision}.
     * Caller {@code mapping}/{@code snapshot} is rejected (not a parallel live-state channel).
     */
    @PostMapping("/twin/rolling-horizon")
    public Map<String, Object> twinRollingHorizon(
            @RequestBody Map<String, Object> body,
            Authentication authentication
    ) {
        Map<String, Object> canonical = canonicalizeModelPath(body != null ? body : Map.of(), authentication);
        Object pathObj = canonical.get("modelPath");
        if (pathObj == null || String.valueOf(pathObj).isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "modelPath is required");
        }
        requireScope(String.valueOf(pathObj), authentication);
        objectAccessService.requireWrite(String.valueOf(pathObj), authentication);
        try {
            // MEMBER also enforced by SimMemberAclFilter; keep local wrap as belt-and-suspenders.
            return VariableAclRequestContext.callAsMember(
                    authentication,
                    () -> twinService.runRollingHorizon(canonical)
            );
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    /**
     * Compare forecast vs fact KPI rows (MES plan/fact stub).
     * Body: {@code forecast[]}, {@code fact[]}; optional {@code spec}, {@code modelPath}.
     */
    @PostMapping("/twin/plan-fact")
    public Map<String, Object> twinPlanFact(
            @RequestBody Map<String, Object> body,
            Authentication authentication
    ) {
        requireReadStub(body, authentication);
        try {
            return VariableAclRequestContext.callAsMember(
                    authentication,
                    () -> twinService.comparePlanFact(canonicalizeModelPath(body, authentication))
            );
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    /**
     * Parse a CSV or XLSX workbook into rows. Column rename is caller-supplied; this endpoint
     * does not apply an industry schema.
     */
    @PostMapping("/import/tabular")
    public Map<String, Object> importTabular(
            @RequestBody Map<String, Object> body,
            Authentication authentication
    ) {
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "authentication required");
        }
        if (body == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "body is required");
        }
        String filename = body.get("filename") == null ? "table.csv" : String.valueOf(body.get("filename"));
        String sheet = body.get("sheet") == null ? null : String.valueOf(body.get("sheet"));
        byte[] bytes;
        if (body.get("base64") instanceof String b64 && !b64.isBlank()) {
            try {
                bytes = Base64.getDecoder().decode(b64);
            } catch (IllegalArgumentException ex) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "base64 is not valid");
            }
        } else if (body.get("text") instanceof String text) {
            bytes = text.getBytes(StandardCharsets.UTF_8);
        } else {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "text or base64 is required");
        }
        if (bytes.length > 2_000_000) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "table exceeds 2000000 bytes");
        }
        Map<String, String> rename = new LinkedHashMap<>();
        if (body.get("rename") instanceof Map<?, ?> map) {
            for (var entry : map.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    rename.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
                }
            }
        }
        try {
            TabularTable table = TabularSources.read(filename, bytes, sheet, rename);
            int cap = 5_000;
            List<Map<String, String>> rows = table.rows().size() > cap
                    ? table.rows().subList(0, cap)
                    : table.rows();
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("name", table.name());
            out.put("columns", table.columns());
            out.put("rows", rows);
            out.put("rowCount", table.rows().size());
            out.put("truncated", table.rows().size() > cap);
            out.put("errors", table.errors());
            return out;
        } catch (IOException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @PostMapping("/experiments")
    public Map<String, Object> startExperiment(
            @RequestBody StartExperimentRequest request,
            Authentication authentication
    ) {
        if (request.modelPath() == null || request.modelPath().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "modelPath is required");
        }
        String canonical = canonicalPath(request.modelPath(), authentication);
        requireScope(canonical, authentication);
        // Start mutates hub progress vars and queues compute — require write, not read-only VIEWER.
        objectAccessService.requireWrite(canonical, authentication);
        if (Boolean.FALSE.equals(request.async())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "async=false is not supported on REST; queue a sim_run job (omit async or set async=true)"
            );
        }
        if (request.horizonMinutes() != null
                && (!Double.isFinite(request.horizonMinutes())
                || request.horizonMinutes() <= 0
                || request.horizonMinutes() > MAX_HORIZON_MINUTES)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "horizonMinutes must be a positive finite number up to " + (long) MAX_HORIZON_MINUTES
            );
        }
        if (request.timeOriginMinutes() != null
                && (!Double.isFinite(request.timeOriginMinutes()) || request.timeOriginMinutes() < 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "timeOriginMinutes must be a finite number >= 0");
        }
        String user = authentication != null ? authentication.getName() : "anonymous";
        try {
            return experimentService.createAndQueueRun(
                    canonical,
                    request.params(),
                    request.seed(),
                    user,
                    true,
                    request.horizonMinutes(),
                    request.timeOriginMinutes()
            );
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
    }

    @GetMapping("/runs/{runId}")
    public Map<String, Object> getRun(@PathVariable UUID runId, Authentication authentication) {
        requireReadRun(runId, authentication);
        return experimentService.getRun(runId);
    }

    @PostMapping("/runs/{runId}/cancel")
    public Map<String, Object> cancel(@PathVariable UUID runId, Authentication authentication) {
        // Cancel mutates run/job state — require write on the model path (same bar as start).
        requireWriteRun(runId, authentication);
        sessionRegistry.get(runId).ifPresent(rc -> rc.setPaused(false));
        boolean ok = experimentService.cancelRun(runId);
        return Map.of("runId", runId.toString(), "cancelRequested", ok);
    }

    @GetMapping("/runs/{runId}/control")
    public Map<String, Object> getControl(@PathVariable UUID runId, Authentication authentication) {
        requireReadRun(runId, authentication);
        return sessionRegistry.statusOrInactive(runId);
    }

    @PostMapping("/runs/{runId}/pause")
    public Map<String, Object> pause(@PathVariable UUID runId, Authentication authentication) {
        requireWriteRun(runId, authentication);
        RunControl control = requireActiveControl(runId);
        control.setPaused(true);
        return sessionRegistry.statusOrInactive(runId);
    }

    @PostMapping("/runs/{runId}/resume")
    public Map<String, Object> resume(@PathVariable UUID runId, Authentication authentication) {
        requireWriteRun(runId, authentication);
        RunControl control = requireActiveControl(runId);
        control.setPaused(false);
        return sessionRegistry.statusOrInactive(runId);
    }

    @PutMapping("/runs/{runId}/speed")
    public Map<String, Object> setSpeed(
            @PathVariable UUID runId,
            @RequestBody SpeedRequest request,
            Authentication authentication
    ) {
        requireWriteRun(runId, authentication);
        RunControl control = requireActiveControl(runId);
        double speed = request != null && request.speed() != null ? request.speed() : 1.0;
        try {
            control.setSpeedMultiplier(speed);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ex.getMessage(), ex);
        }
        return sessionRegistry.statusOrInactive(runId);
    }

    @PutMapping("/runs/{runId}/inspect")
    public Map<String, Object> setInspect(
            @PathVariable UUID runId,
            @RequestBody InspectRequest request,
            Authentication authentication
    ) {
        requireWriteRun(runId, authentication);
        RunControl control = requireActiveControl(runId);
        Integer entityId = null;
        if (request != null && request.entityId() != null) {
            entityId = request.entityId();
        }
        control.setInspectEntityId(entityId);
        return sessionRegistry.statusOrInactive(runId);
    }

    @GetMapping("/runs/{runId}/export.xlsx")
    public ResponseEntity<byte[]> exportXlsx(@PathVariable UUID runId, Authentication authentication) {
        requireReadRun(runId, authentication);
        byte[] bytes = experimentService.exportRunExcel(runId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"sim-run-" + runId + ".xlsx\"")
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(bytes);
    }

    private RunControl requireActiveControl(UUID runId) {
        return sessionRegistry.get(runId).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.CONFLICT, sessionRegistry.owner(runId).isPresent()
                        ? "Interactive control requires the owning worker (localControl=false on this node)"
                        : "Run is not interactively active: " + runId));
    }

    private void requireReadRun(UUID runId, Authentication authentication) {
        runAccessGuard.requireReadRun(runId, authentication);
    }

    private void requireWriteRun(UUID runId, Authentication authentication) {
        runAccessGuard.requireWriteRun(runId, authentication);
    }

    /** Stub write endpoints: always require auth; when {@code modelPath} is present, same write ACL. */
    private void requireWriteStub(Map<String, Object> body, Authentication authentication) {
        requireAuthenticated(authentication);
        Object rawPath = body != null ? body.get("modelPath") : null;
        if (rawPath instanceof String modelPath && !modelPath.isBlank()) {
            String canonical = canonicalPath(modelPath, authentication);
            requireScope(canonical, authentication);
            objectAccessService.requireWrite(canonical, authentication);
        }
    }

    /** Twin read endpoints: always require auth; when {@code modelPath} is present, read ACL. */
    private void requireReadStub(Map<String, Object> body, Authentication authentication) {
        requireAuthenticated(authentication);
        Object rawPath = body != null ? body.get("modelPath") : null;
        if (rawPath instanceof String modelPath && !modelPath.isBlank()) {
            String canonical = canonicalPath(modelPath, authentication);
            requireScope(canonical, authentication);
            objectAccessService.requireRead(canonical, authentication);
        }
    }

    private static void requireAuthenticated(Authentication authentication) {
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "authentication required");
        }
    }

    /** Rewrites {@code modelPath} to canonical form when tenant virtual roots are active. */
    private Map<String, Object> canonicalizeModelPath(Map<String, Object> body, Authentication authentication) {
        if (body == null) {
            return Map.of();
        }
        Object rawPath = body.get("modelPath");
        if (!(rawPath instanceof String modelPath) || modelPath.isBlank()) {
            return body;
        }
        String canonical = canonicalPath(modelPath, authentication);
        if (canonical.equals(modelPath)) {
            return body;
        }
        Map<String, Object> copy = new LinkedHashMap<>(body);
        copy.put("modelPath", canonical);
        return copy;
    }

    private String canonicalPath(String path, Authentication authentication) {
        return runAccessGuard.canonicalPath(path, authentication);
    }

    private void requireScope(String path, Authentication authentication) {
        runAccessGuard.requireScope(path, authentication);
    }

    public record CreateModelRequest(
            String name,
            String displayName,
            String parentPath,
            Map<String, Object> document
    ) {
    }

    public record CompileRequest(String path, Map<String, Object> document) {
    }

    public record StartExperimentRequest(
            String modelPath,
            Map<String, Double> params,
            Long seed,
            Boolean async,
            Double horizonMinutes,
            Double timeOriginMinutes
    ) {
        public StartExperimentRequest(String modelPath, Map<String, Double> params, Long seed, Boolean async) {
            this(modelPath, params, seed, async, null, null);
        }
    }

    public record SpeedRequest(Double speed) {
    }

    public record InspectRequest(Integer entityId) {
    }

    public record MonteCarloExperimentRequest(
            String modelPath,
            String name,
            Map<String, Double> baseParams,
            Map<String, Double> params,
            Long baseSeed,
            String seedPolicy,
            String stopRule,
            String primaryKpi,
            Double ciHalfWidthTarget,
            Integer minReplications,
            Integer maxReplications,
            List<String> kpiNames,
            Boolean useParallel
    ) {
    }

    public record SensitivityExperimentRequest(
            String modelPath,
            String name,
            Map<String, Double> baseParams,
            Long baseSeed,
            String seedPolicy,
            int replicationsPerLevel,
            List<String> kpiNames,
            List<FactorLevelsRequest> factors,
            Boolean useParallel
    ) {
    }

    public record CrnCompareExperimentRequest(
            String modelPath,
            String name,
            Map<String, Double> baseParams,
            Map<String, Double> paramsA,
            Map<String, Double> paramsB,
            Long baseSeed,
            String primaryKpi,
            Integer replications,
            List<String> kpiNames,
            Boolean useParallel
    ) {
    }

    public record FactorLevelsRequest(String parameterName, List<Double> levels) {
    }

    private static String requireModelPath(String modelPath) {
        if (modelPath == null || modelPath.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "modelPath is required");
        }
        return modelPath;
    }

    private static String stringOrNull(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
