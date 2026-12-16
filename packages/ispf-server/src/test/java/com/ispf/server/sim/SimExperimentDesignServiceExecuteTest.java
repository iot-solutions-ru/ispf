package com.ispf.server.sim;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.experiment.ParallelExperimentFanOut;
import com.ispf.plugin.sim.model.SimModelCompiler;
import com.ispf.server.platform.PlatformJobService;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SimExperimentDesignServiceExecuteTest {

    @Mock
    JdbcTemplate jdbcTemplate;

    @Mock
    PlatformJobService jobService;

    @Mock
    SimModelService modelService;

    @Test
    void crnCompareJobPutsCrnCompareInResult() {
        UUID experimentId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        String modelPath = "root.platform.sim.models.crn-demo";

        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("baseParams", Map.of());
        spec.put("baseSeed", 42L);
        spec.put("seedPolicy", "CRN");
        spec.put("stopRule", "FIXED");
        spec.put("primaryKpi", "sojourn.mean");
        spec.put("minReplications", 4);
        spec.put("maxReplications", 4);
        spec.put("kpiNames", List.of("sojourn.mean"));
        spec.put("factors", List.of());
        spec.put("useParallel", false);

        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("type", ParallelExperimentFanOut.DESIGN_CRN_COMPARE);
        plan.put("spec", spec);
        plan.put("params", Map.of());
        plan.put("paramsA", Map.of("serversCount", 1.0));
        plan.put("paramsB", Map.of("serversCount", 2.0));
        plan.put("primaryKpi", "sojourn.mean");

        String planJson;
        try {
            planJson = new ObjectMapper().writeValueAsString(plan);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("experiment_id", experimentId);
        row.put("model_path", modelPath);
        row.put("name", "crn");
        row.put("status", "QUEUED");
        row.put("plan_json", planJson);
        row.put("created_by", "test");
        when(jdbcTemplate.queryForList(anyString(), eq(experimentId))).thenReturn(List.of(row));
        when(modelService.compilePath(modelPath)).thenReturn(compileMm(1, 0.5, 1.0, 4_000));
        when(jdbcTemplate.update(anyString(), any(), any(), any())).thenReturn(1);
        when(jdbcTemplate.update(anyString(), any(), any(), any(), any())).thenReturn(1);

        SimExperimentDesignService service =
                new SimExperimentDesignService(jdbcTemplate, new ObjectMapper(), jobService, modelService);
        Map<String, Object> result = service.executeDesignJob(
                experimentId,
                modelPath,
                ParallelExperimentFanOut.DESIGN_CRN_COMPARE,
                Map.of(),
                jobId,
                jobService,
                new AtomicBoolean(false)
        );

        assertThat(result.get("status")).isEqualTo("COMPLETED");
        assertThat(result.get("design")).isEqualTo(ParallelExperimentFanOut.DESIGN_CRN_COMPARE);
        assertThat(result.get("crnCompare")).isInstanceOf(Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> crn = (Map<String, Object>) result.get("crnCompare");
        assertThat(crn.get("primaryKpi")).isEqualTo("sojourn.mean");
        assertThat(crn.get("pairedDifference")).isInstanceOf(Map.class);
        assertThat(((Number) crn.get("replications")).intValue()).isGreaterThan(0);
        verify(jobService).updateProgress(eq(jobId), eq(100.0), eq("completed"));
        verify(jdbcTemplate).update(contains("plan_json"), eq("COMPLETED"), any(), any(), eq(experimentId));
    }

    private static CompiledSimModel compileMm(int servers, double arrival, double service, long horizonMin) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "crn-exec-mm");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", horizonMin + "m", "tickResolutionMs", 1_000));
        doc.put("distributions", List.of(
                Map.of("id", "arr", "type", "exponential", "mean", 1.0 / arrival),
                Map.of("id", "svc", "type", "exponential", "mean", 1.0 / service)
        ));
        doc.put("parameters", List.of(Map.of("name", "serversCount", "type", "int", "default", servers)));
        doc.put("resources", List.of(Map.of("id", "servers", "kind", "pool", "capacity", "param.serversCount")));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of("id", "src", "block", "Source", "agent", "Job", "interarrival", "dist.arr", "next", "svc"));
        flow.add(Map.of(
                "id", "svc",
                "block", "Service",
                "seize", List.of("servers"),
                "delay", "dist.svc",
                "next", "sink"
        ));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);
        doc.put("outputs", Map.of("kpi", List.of("departures", "sojourn.mean")));
        return new SimModelCompiler().compile(doc);
    }
}
