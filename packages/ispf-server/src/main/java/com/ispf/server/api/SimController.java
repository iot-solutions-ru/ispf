package com.ispf.server.api;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.sim.SimExperimentService;
import com.ispf.server.sim.SimModelService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/sim")
public class SimController {

    private final SimModelService modelService;
    private final SimExperimentService experimentService;
    private final ObjectAccessService objectAccessService;

    public SimController(
            SimModelService modelService,
            SimExperimentService experimentService,
            ObjectAccessService objectAccessService
    ) {
        this.modelService = modelService;
        this.experimentService = experimentService;
        this.objectAccessService = objectAccessService;
    }

    @PostMapping("/models")
    public Map<String, Object> createModel(
            @RequestBody CreateModelRequest request,
            Authentication authentication
    ) {
        String parent = request.parentPath() != null && !request.parentPath().isBlank()
                ? request.parentPath()
                : SimModelService.SIM_MODELS_ROOT;
        objectAccessService.requireWrite(parent, authentication);
        String path = modelService.createModel(parent, request.name(), request.displayName(), request.document());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("path", path);
        return out;
    }

    @GetMapping("/models/by-path")
    public Map<String, Object> getModel(@RequestParam String path, Authentication authentication) {
        objectAccessService.requireRead(path, authentication);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("path", path);
        out.put("document", modelService.getModelDocument(path));
        return out;
    }

    @PutMapping("/models/by-path")
    public Map<String, Object> saveModel(
            @RequestParam String path,
            @RequestBody Map<String, Object> document,
            Authentication authentication
    ) {
        objectAccessService.requireWrite(path, authentication);
        return modelService.saveModelDocument(path, document);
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
            objectAccessService.requireRead(request.path(), authentication);
            compiled = modelService.compilePath(request.path());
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

    @PostMapping("/experiments")
    public Map<String, Object> startExperiment(
            @RequestBody StartExperimentRequest request,
            Authentication authentication
    ) {
        if (request.modelPath() == null || request.modelPath().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "modelPath is required");
        }
        objectAccessService.requireRead(request.modelPath(), authentication);
        if (Boolean.FALSE.equals(request.async())) {
            // Sync runs hold an HTTP thread and must not run inside a DB transaction.
            // Use platform_jobs (async=true, default) for all REST starts in Э1.
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "async=false is not supported on REST; queue a sim_run job (omit async or set async=true)"
            );
        }
        String user = authentication != null ? authentication.getName() : "anonymous";
        return experimentService.createAndQueueRun(
                request.modelPath(),
                request.params(),
                request.seed(),
                user,
                true
        );
    }

    @GetMapping("/runs/{runId}")
    public Map<String, Object> getRun(@PathVariable UUID runId, Authentication authentication) {
        requireReadRun(runId, authentication);
        return experimentService.getRun(runId);
    }

    @PostMapping("/runs/{runId}/cancel")
    public Map<String, Object> cancel(@PathVariable UUID runId, Authentication authentication) {
        requireReadRun(runId, authentication);
        boolean ok = experimentService.cancelRun(runId);
        return Map.of("runId", runId.toString(), "cancelRequested", ok);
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

    private void requireReadRun(UUID runId, Authentication authentication) {
        String modelPath = experimentService.modelPathOfRun(runId);
        objectAccessService.requireRead(modelPath, authentication);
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
            Boolean async
    ) {
    }
}
