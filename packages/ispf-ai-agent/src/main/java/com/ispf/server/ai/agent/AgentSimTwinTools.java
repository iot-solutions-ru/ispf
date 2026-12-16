package com.ispf.server.ai.agent;

import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.sim.SimTwinService;
import com.ispf.server.tenant.TenantScopeService;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Thin agent wrappers for E5 digital-twin library façades ({@link SimTwinService}).
 * No ERP adapters — caller supplies snapshot / KPI JSON.
 */
final class AgentSimTwinTools {

    private AgentSimTwinTools() {
    }

    static List<PlatformAgentTool> all(
            SimTwinService twinService,
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService
    ) {
        return List.of(
                mapLiveStateTool(twinService, objectAccessService, tenantScopeService),
                rollingHorizonTool(twinService, objectAccessService, tenantScopeService),
                planFactTool(twinService, objectAccessService, tenantScopeService)
        );
    }

    private static PlatformAgentTool mapLiveStateTool(
            SimTwinService twinService,
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "sim_map_live_state";
            }

            @Override
            public String description() {
                return "Map a live-state snapshot through a twin mapping document to sim params/initState "
                        + "and a completeness report. Args: mapping (object), snapshot (object); "
                        + "optional modelPath for ACL. Returns params, initState, initMap, completeness.";
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                try {
                    enforceOptionalModelPath(arguments, context, objectAccessService, tenantScopeService, false);
                    Map<String, Object> result = twinService.mapLiveState(arguments);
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
            TenantScopeService tenantScopeService
    ) {
        return new PlatformAgentTool() {
            @Override
            public String name() {
                return "sim_run_rolling_horizon";
            }

            @Override
            public String description() {
                return "Run a rolling-horizon schedule (per-window duration + warm-start). "
                        + "Args: plan (object); modelPath OR document; optional mapping+snapshot, warmStart. "
                        + "Write ACL when modelPath is set.";
            }

            @Override
            public Map<String, Object> execute(Map<String, Object> arguments, AgentContext context) {
                try {
                    enforceOptionalModelPath(arguments, context, objectAccessService, tenantScopeService, true);
                    Map<String, Object> result = twinService.runRollingHorizon(arguments);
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
            TenantScopeService tenantScopeService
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
                    enforceOptionalModelPath(arguments, context, objectAccessService, tenantScopeService, false);
                    Map<String, Object> result = twinService.comparePlanFact(arguments);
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

    private static void enforceOptionalModelPath(
            Map<String, Object> arguments,
            AgentContext context,
            ObjectAccessService objectAccessService,
            TenantScopeService tenantScopeService,
            boolean write
    ) {
        String path = stringArg(arguments, "modelPath");
        if (path.isBlank()) {
            return;
        }
        var auth = context.authentication();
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
