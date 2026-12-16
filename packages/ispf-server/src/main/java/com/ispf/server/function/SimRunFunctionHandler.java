package com.ispf.server.function;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.security.AuthorPrincipalResolver;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.sim.SimExperimentService;
import com.ispf.server.spi.SimObjectAccess;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Built-in hub function to start a sim run via BFF ({@code /api/v1/bff/invoke}).
 * Host must be SINGLETON/INSTANCE (not DEVICE) per ADR-0060.
 */
@Component
public class SimRunFunctionHandler implements FunctionHandler {

    private static final DataSchema OUT = DataSchema.builder("simRunResult")
            .field("error_code", FieldType.STRING)
            .field("error_message", FieldType.STRING)
            .field("runId", FieldType.STRING)
            .field("jobId", FieldType.STRING)
            .field("status", FieldType.STRING)
            .build();

    private final SimObjectAccess simObjectAccess;
    private final SimExperimentService experimentService;
    private final ObjectAccessService objectAccessService;
    private final AuthorPrincipalResolver authorPrincipalResolver;
    private TenantScopeService tenantScopeService;
    private TenantVirtualRootService tenantVirtualRootService;

    public SimRunFunctionHandler(
            SimObjectAccess simObjectAccess,
            SimExperimentService experimentService,
            ObjectAccessService objectAccessService,
            AuthorPrincipalResolver authorPrincipalResolver
    ) {
        this.simObjectAccess = simObjectAccess;
        this.experimentService = experimentService;
        this.objectAccessService = objectAccessService;
        this.authorPrincipalResolver = authorPrincipalResolver;
    }

    @Autowired(required = false)
    void setTenantServices(
            TenantScopeService tenantScopeService,
            TenantVirtualRootService tenantVirtualRootService
    ) {
        this.tenantScopeService = tenantScopeService;
        this.tenantVirtualRootService = tenantVirtualRootService;
    }

    @Override
    public boolean supports(String objectPath, String functionName) {
        if (!"sim_run".equals(functionName) && !"simRun".equals(functionName)) {
            return false;
        }
        PlatformObject node = simObjectAccess.findByPath(objectPath).orElse(null);
        return node != null && node.functions().containsKey(functionName);
    }

    @Override
    public DataRecord invoke(String objectPath, String functionName, DataRecord input) {
        Map<String, Object> in = input != null ? input.firstRow() : Map.of();
        String modelPath = String.valueOf(in.getOrDefault("modelPath", ""));
        if (modelPath.isBlank()) {
            throw new IllegalArgumentException("modelPath is required");
        }
        Authentication caller = authorPrincipalResolver.currentAuthentication();
        String canonical = modelPath;
        if (tenantVirtualRootService != null) {
            canonical = tenantVirtualRootService.toCanonical(modelPath, caller);
        }
        if (tenantScopeService != null && canonical != null && !canonical.isBlank()) {
            tenantScopeService.requirePathInScope(canonical, caller);
        }
        // Invoke ACL on the hub is enforced by the function pipeline; starting a run needs write on the model
        // (progress variables + compute queue), same bar as REST POST /experiments.
        objectAccessService.requireWrite(canonical, caller);

        boolean async = !Boolean.FALSE.equals(in.get("async"));
        if (!async) {
            throw new IllegalArgumentException(
                    "async=false is not supported for sim_run; queue a platform job (omit async or set true)");
        }
        Long seed = in.get("seed") instanceof Number n ? n.longValue() : null;
        Map<String, Double> params = SimExperimentService.toDoubleMap(in.get("params"));
        String createdBy = authorPrincipalResolver.authorName(caller);
        if (createdBy == null || createdBy.isBlank()) {
            createdBy = "anonymous";
        }
        Map<String, Object> result = experimentService.createAndQueueRun(canonical, params, seed, createdBy, true);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("error_code", "OK");
        out.put("error_message", "");
        out.put("runId", String.valueOf(result.getOrDefault("runId", "")));
        out.put("jobId", String.valueOf(result.getOrDefault("jobId", "")));
        out.put("status", String.valueOf(result.getOrDefault("status", "")));
        return DataRecord.single(OUT, out);
    }
}
