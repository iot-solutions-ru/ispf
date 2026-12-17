package com.ispf.server.ai.agent;

import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.security.acl.VariableAclRequestContext;
import com.ispf.server.sim.SimModelService;
import com.ispf.server.sim.SimTwinBindingService;
import com.ispf.server.sim.SimTwinService;
import com.ispf.server.tenant.TenantScopeService;
import com.ispf.server.tenant.TenantVirtualRootService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Thin agent wrappers for E5 digital-twin library façades ({@link SimTwinService})
 * and tree bind preview ({@link SimTwinBindingService}).
 * No ERP adapters — caller supplies snapshot / KPI JSON (or modelPath + bindings document).
 */
final class AgentSimTwinTools {

    private AgentSimTwinTools() {
    }

    static List<PlatformAgentTool> all(
            SimTwinService twinService,
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService,
            TenantVirtualRootService tenantVirtualRootService
    ) {
        return all(twinService, null, null, objectAccessService, tenantScopeService, tenantVirtualRootService);
    }

    static List<PlatformAgentTool> all(
            SimTwinService twinService,
            SimTwinBindingService bindingService,
            SimModelService modelService,
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService,
            TenantVirtualRootService tenantVirtualRootService
    ) {
        List<PlatformAgentTool> tools = new ArrayList<>();
        if (twinService != null) {
            tools.add(mapLiveStateTool(twinService, objectAccessService, tenantScopeService, tenantVirtualRootService));
            tools.add(rollingHorizonTool(twinService, objectAccessService, tenantScopeService, tenantVirtualRootService));
            tools.add(planFactTool(twinService, objectAccessService, tenantScopeService, tenantVirtualRootService));
        }
        if (bindingService != null && modelService != null) {
            tools.add(bindPreviewTool(
                    bindingService, modelService, objectAccessService, tenantScopeService, tenantVirtualRootService));
        }
        return List.copyOf(tools);
    }

    private static PlatformAgentTool mapLiveStateTool(
            SimTwinService twinService,
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService,
            TenantVirtualRootService tenantVirtualRootService
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "sim_map_live_state";
            }

            @Override
            public String description() {
                return "Resolve sim live params/initState from the object tree via model bindings. "
                        + "Args: modelPath (required); optional document; optional object-tree snapshot "
                        + "with import:true (thin write into tree variables; not a parallel engine channel). "
                        + "Returns params, initState, initMap, completeness.";
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                try {
                    boolean importRequested = arguments != null
                            && (Boolean.TRUE.equals(arguments.get("import"))
                            || "true".equalsIgnoreCase(String.valueOf(arguments.get("import"))));
                    enforceOptionalModelPath(
                            arguments,
                            context,
                            objectAccessService,
                            tenantScopeService,
                            tenantVirtualRootService,
                            importRequested || (arguments != null && arguments.get("snapshot") instanceof Map<?, ?>)
                    );
                    Map<String, Object> result = VariableAclRequestContext.callAsMember(
                            context.authentication(),
                            () -> twinService.mapLiveState(arguments)
                    );
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("status", "OK");
                    out.putAll(result);
                    return out;
                } catch (Exception ex) {
                    return Map.of("status", "ERROR", "error", ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
                }
            }
        };
    }

    private static PlatformAgentTool rollingHorizonTool(
            SimTwinService twinService,
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService,
            TenantVirtualRootService tenantVirtualRootService
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "sim_run_rolling_horizon";
            }

            @Override
            public String description() {
                return "Run a rolling-horizon schedule (per-window duration + warm-start). "
                        + "Live inputs come from tree bindings. Args: plan (object); modelPath (required); "
                        + "optional document, warmStart, preferLive or warmStartCollision "
                        + "(CARRY_WINS|LIVE_WINS; default CARRY_WINS). mapping/snapshot rejected. "
                        + "Write ACL on modelPath. Plan caps: max 48 windows / 10080 total minutes.";
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                try {
                    enforceOptionalModelPath(
                            arguments, context, objectAccessService, tenantScopeService, tenantVirtualRootService, true);
                    Map<String, Object> result = VariableAclRequestContext.callAsMember(
                            context.authentication(),
                            () -> twinService.runRollingHorizon(arguments)
                    );
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("status", "OK");
                    out.putAll(result);
                    return out;
                } catch (Exception ex) {
                    return Map.of("status", "ERROR", "error", ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
                }
            }
        };
    }

    private static PlatformAgentTool planFactTool(
            SimTwinService twinService,
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService,
            TenantVirtualRootService tenantVirtualRootService
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "sim_compare_plan_fact";
            }

            @Override
            public String description() {
                return "Compare forecast vs fact KPI rows (MES plan/fact stub). "
                        + "Args: forecast[], fact[], optional spec {relativeTolerance, absoluteTolerance}, "
                        + "optional modelPath for ACL.";
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                try {
                    enforceOptionalModelPath(
                            arguments, context, objectAccessService, tenantScopeService, tenantVirtualRootService, false);
                    Map<String, Object> result = VariableAclRequestContext.callAsMember(
                            context.authentication(),
                            () -> twinService.comparePlanFact(arguments)
                    );
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("status", "OK");
                    out.put("compare", result);
                    return out;
                } catch (Exception ex) {
                    return Map.of("status", "ERROR", "error", ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
                }
            }
        };
    }

    private static PlatformAgentTool bindPreviewTool(
            SimTwinBindingService bindingService,
            SimModelService modelService,
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService,
            TenantVirtualRootService tenantVirtualRootService
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "sim_bind_preview";
            }

            @Override
            public String description() {
                return "Preview sim-model-v1 bindings / population against the live object tree. "
                        + "Args: modelPath (required for ACL + tree context); optional document override. "
                        + "Returns params, init, matchedUnitCount, warnings (and expanded/snapshot).";
            }

            @Override
            @SuppressWarnings("unchecked")
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                try {
                    enforceOptionalModelPath(
                            arguments, context, objectAccessService, tenantScopeService, tenantVirtualRootService, false);
                    String modelPath = stringArg(arguments, "modelPath");
                    if (modelPath.isBlank()) {
                        throw new IllegalArgumentException("modelPath is required");
                    }
                    Map<String, Object> result = VariableAclRequestContext.callAsMember(
                            context.authentication(),
                            () -> {
                                Map<String, Object> document;
                                if (arguments != null && arguments.get("document") instanceof Map<?, ?> rawDoc) {
                                    document = new LinkedHashMap<>((Map<String, Object>) rawDoc);
                                } else {
                                    document = modelService.getModelDocument(modelPath);
                                }
                                return bindingService.preview(document, modelPath);
                            }
                    );
                    Map<String, Object> out = new LinkedHashMap<>();
                    out.put("status", "OK");
                    out.putAll(result);
                    return out;
                } catch (Exception ex) {
                    return Map.of("status", "ERROR", "error", ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName());
                }
            }
        };
    }

    /**
     * Canonicalizes {@code modelPath} when tenant virtual roots are active (same as {@code SimController}),
     * then applies scope + ACL. Mutates {@code arguments} so compile uses the canonical path.
     */
    static void enforceOptionalModelPath(
            Map<String, Object> arguments,
            AgentContext context,
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService,
            TenantVirtualRootService tenantVirtualRootService,
            boolean write
    ) {
        String path = stringArg(arguments, "modelPath");
        if (path.isBlank()) {
            return;
        }
        var auth = context.authentication();
        if (tenantVirtualRootService != null) {
            path = tenantVirtualRootService.toCanonical(path, auth);
            if (arguments != null) {
                try {
                    arguments.put("modelPath", path);
                } catch (UnsupportedOperationException immutable) {
                    throw new IllegalArgumentException("modelPath arguments map must be mutable", immutable);
                }
            }
        }
        if (!tenantScopeService.isPathVisible(path, auth)) {
            throw new IllegalArgumentException("Tenant scope denied for " + path);
        }
        if (write) {
            objectAccessService.requireWrite(path, auth);
        } else {
            objectAccessService.requireRead(path, auth);
        }
    }

    private static String stringArg(Map<String, Object> args, String key) {
        if (args == null) {
            return "";
        }
        Object value = args.get(key);
        return value == null ? "" : String.valueOf(value).trim();
    }
}
