package com.ispf.server.api;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.server.sim.SimExperimentService;
import com.ispf.server.sim.SimModelService;
import org.springframework.http.HttpHeaders;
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

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/sim")
public class SimController {

    private final SimModelService modelService;
    private final SimExperimentService experimentService;

    public SimController(SimModelService modelService, SimExperimentService experimentService) {
        this.modelService = modelService;
        this.experimentService = experimentService;
    }

    @PostMapping("/models")
    public Map<String, Object> createModel(@RequestBody CreateModelRequest request) {
        String path = modelService.createModel(request.name(), request.displayName(), request.document());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("path", path);
        return out;
    }

    @GetMapping("/models/by-path")
    public Map<String, Object> getModel(@RequestParam String path) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("path", path);
        out.put("document", modelService.getModelDocument(path));
        return out;
    }

    @PutMapping("/models/by-path")
    public Map<String, Object> saveModel(@RequestParam String path, @RequestBody Map<String, Object> document) {
        return modelService.saveModelDocument(path, document);
    }

    @PostMapping("/models/validate")
    public Map<String, Object> validate(@RequestBody Map<String, Object> document) {
        return modelService.validate(document);
    }

    @PostMapping("/models/compile")
    public Map<String, Object> compile(@RequestBody CompileRequest request) {
        CompiledSimModel compiled = request.path() != null && !request.path().isBlank()
                ? modelService.compilePath(request.path())
                : modelService.compileDocument(request.document());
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
        String user = authentication != null ? authentication.getName() : "anonymous";
        return experimentService.createAndQueueRun(
                request.modelPath(),
                request.params(),
                request.seed(),
                user,
                request.async() == null || request.async()
        );
    }

    @GetMapping("/runs/{runId}")
    public Map<String, Object> getRun(@PathVariable UUID runId) {
        return experimentService.getRun(runId);
    }

    @PostMapping("/runs/{runId}/cancel")
    public Map<String, Object> cancel(@PathVariable UUID runId) {
        boolean ok = experimentService.cancelRun(runId);
        return Map.of("runId", runId.toString(), "cancelRequested", ok);
    }

    @GetMapping("/runs/{runId}/export.xlsx")
    public ResponseEntity<byte[]> exportXlsx(@PathVariable UUID runId) {
        byte[] bytes = experimentService.exportRunExcel(runId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"sim-run-" + runId + ".xlsx\"")
                .contentType(MediaType.parseMediaType(
                        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(bytes);
    }

    public record CreateModelRequest(String name, String displayName, Map<String, Object> document) {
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
