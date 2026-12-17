package com.ispf.server.sim;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.experiment.ExperimentFactor;
import com.ispf.plugin.sim.experiment.OptimizerApi;
import com.ispf.plugin.sim.experiment.ParallelExperimentFanOut;
import com.ispf.plugin.sim.model.SimModelCompiler;
import com.ispf.server.platform.PlatformJobService;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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

    @org.junit.jupiter.api.BeforeEach
    void allowOwnedUpdates() {
        org.mockito.Mockito.lenient().when(jobService.writeOwned(any(), any()))
                .thenAnswer(call -> call.getArgument(1, java.util.function.IntSupplier.class).getAsInt());
    }

    @Test
    void reclaimedCompletedDesignReturnsSavedResultWithoutRecomputation() {
        UUID id = UUID.randomUUID();
        when(jdbcTemplate.queryForList(anyString(), eq(id))).thenReturn(java.util.List.of(Map.of(
                "status", "COMPLETED", "plan_json", "{\"results\":{\"marker\":42}}")));
        var service = new SimExperimentDesignService(jdbcTemplate, new ObjectMapper(), jobService,
                modelService, org.mockito.Mockito.mock(SimTwinBindingService.class));
        var result = service.executeDesignJob(id, "root.model", "monte_carlo", Map.of(),
                UUID.randomUUID(), jobService, new java.util.concurrent.atomic.AtomicBoolean());
        org.junit.jupiter.api.Assertions.assertEquals(42, result.get("marker"));
        org.mockito.Mockito.verifyNoInteractions(modelService, jobService);
    }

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
        when(modelService.compileDocument(org.mockito.ArgumentMatchers.anyMap())).thenReturn(compileMm(1, 0.5, 1.0, 4_000));
        when(jdbcTemplate.update(anyString(), any(), any(), any())).thenReturn(1);
        when(jdbcTemplate.update(anyString(), any(), any(), any(), any())).thenReturn(1);

        SimExperimentDesignService service =
                new SimExperimentDesignService(jdbcTemplate, new ObjectMapper(), jobService, modelService, testBindings());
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

    @Test
    void optimizerJobPutsOptimizerInResult() {
        UUID experimentId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        String modelPath = "root.platform.sim.models.opt-demo";

        Map<String, Object> optimizerRequest = new LinkedHashMap<>();
        optimizerRequest.put("method", "GRID");
        optimizerRequest.put("sense", "MINIMIZE");
        optimizerRequest.put("primaryKpi", "sojourn.mean");
        optimizerRequest.put("replicationsPerCandidate", 2);
        optimizerRequest.put("baseSeed", 11L);
        optimizerRequest.put("searchSeed", 11L);
        optimizerRequest.put("factors", List.of(Map.of(
                "parameterName", "serversCount",
                "levels", List.of(1.0, 2.0)
        )));

        Map<String, Object> plan = new LinkedHashMap<>();
        plan.put("type", ParallelExperimentFanOut.DESIGN_OPTIMIZER);
        plan.put("spec", Map.of(
                "baseSeed", 11L,
                "seedPolicy", "INDEPENDENT",
                "stopRule", "FIXED",
                "primaryKpi", "sojourn.mean",
                "minReplications", 2,
                "maxReplications", 2,
                "kpiNames", List.of(),
                "useParallel", false
        ));
        plan.put("params", Map.of());
        plan.put("optimizerRequest", optimizerRequest);

        String planJson;
        try {
            planJson = new ObjectMapper().writeValueAsString(plan);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("experiment_id", experimentId);
        row.put("model_path", modelPath);
        row.put("name", "opt");
        row.put("status", "QUEUED");
        row.put("plan_json", planJson);
        row.put("created_by", "test");
        when(jdbcTemplate.queryForList(anyString(), eq(experimentId))).thenReturn(List.of(row));
        when(modelService.compileDocument(org.mockito.ArgumentMatchers.anyMap())).thenReturn(compileMm(1, 0.5, 1.0, 4_000));
        when(jdbcTemplate.update(anyString(), any(), any(), any())).thenReturn(1);
        when(jdbcTemplate.update(anyString(), any(), any(), any(), any())).thenReturn(1);

        SimExperimentDesignService service =
                new SimExperimentDesignService(jdbcTemplate, new ObjectMapper(), jobService, modelService, testBindings());
        Map<String, Object> result = service.executeDesignJob(
                experimentId,
                modelPath,
                ParallelExperimentFanOut.DESIGN_OPTIMIZER,
                Map.of(),
                jobId,
                jobService,
                new AtomicBoolean(false)
        );

        assertThat(result.get("status")).isEqualTo("COMPLETED");
        assertThat(result.get("design")).isEqualTo(ParallelExperimentFanOut.DESIGN_OPTIMIZER);
        assertThat(result.get("optimizer")).isInstanceOf(Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> opt = (Map<String, Object>) result.get("optimizer");
        assertThat(opt.get("method")).isEqualTo("GRID");
        assertThat(opt.get("bestParams")).isInstanceOf(Map.class);
        verify(jobService).updateProgress(eq(jobId), eq(100.0), eq("completed"));
        verify(jdbcTemplate).update(contains("plan_json"), eq("COMPLETED"), any(), any(), eq(experimentId));
    }

    @Test
    void optimizerGridEvalCapMarksExperimentTruncated() {
        OptimizerApi.setEvaluationCapOverrideForTests(2);
        try {
            UUID experimentId = UUID.randomUUID();
            UUID jobId = UUID.randomUUID();
            String modelPath = "root.platform.sim.models.opt-trunc";

            Map<String, Object> optimizerRequest = new LinkedHashMap<>();
            optimizerRequest.put("method", "GRID");
            optimizerRequest.put("sense", "MINIMIZE");
            optimizerRequest.put("primaryKpi", "sojourn.mean");
            optimizerRequest.put("replicationsPerCandidate", 1);
            optimizerRequest.put("baseSeed", 21L);
            optimizerRequest.put("searchSeed", 21L);
            optimizerRequest.put("factors", List.of(Map.of(
                    "parameterName", "serversCount",
                    "levels", List.of(1.0, 2.0, 3.0, 4.0)
            )));

            Map<String, Object> plan = new LinkedHashMap<>();
            plan.put("type", ParallelExperimentFanOut.DESIGN_OPTIMIZER);
            plan.put("spec", Map.of(
                    "baseSeed", 21L,
                    "seedPolicy", "INDEPENDENT",
                    "stopRule", "FIXED",
                    "primaryKpi", "sojourn.mean",
                    "minReplications", 1,
                    "maxReplications", 1,
                    "kpiNames", List.of(),
                    "useParallel", false
            ));
            plan.put("params", Map.of());
            plan.put("optimizerRequest", optimizerRequest);

            String planJson;
            try {
                planJson = new ObjectMapper().writeValueAsString(plan);
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("experiment_id", experimentId);
            row.put("model_path", modelPath);
            row.put("name", "opt-trunc");
            row.put("status", "QUEUED");
            row.put("plan_json", planJson);
            row.put("created_by", "test");
            when(jdbcTemplate.queryForList(anyString(), eq(experimentId))).thenReturn(List.of(row));
            when(modelService.compileDocument(org.mockito.ArgumentMatchers.anyMap())).thenReturn(compileMm(1, 0.5, 1.0, 2_000));
            when(jdbcTemplate.update(anyString(), any(), any(), any())).thenReturn(1);
            when(jdbcTemplate.update(anyString(), any(), any(), any(), any())).thenReturn(1);

            SimExperimentDesignService service =
                    new SimExperimentDesignService(jdbcTemplate, new ObjectMapper(), jobService, modelService, testBindings());
            Map<String, Object> result = service.executeDesignJob(
                    experimentId,
                    modelPath,
                    ParallelExperimentFanOut.DESIGN_OPTIMIZER,
                    Map.of(),
                    jobId,
                    jobService,
                    new AtomicBoolean(false)
            );

            assertThat(result.get("status")).isEqualTo("TRUNCATED");
            @SuppressWarnings("unchecked")
            Map<String, Object> opt = (Map<String, Object>) result.get("optimizer");
            assertThat(opt.get("status")).isEqualTo("TRUNCATED");
            verify(jobService).updateProgress(eq(jobId), eq(100.0), eq("truncated"));
            verify(jdbcTemplate).update(contains("plan_json"), eq("TRUNCATED"), any(), any(), eq(experimentId));
        } finally {
            OptimizerApi.setEvaluationCapOverrideForTests(0);
        }
    }

    @Test
    void queueOptimizerPersistsResolvedSeedsBeforeSave() throws Exception {
        String modelPath = "root.platform.sim.models.opt-seed";
        when(jobService.submit(eq(PlatformJobService.TYPE_SIM_EXPERIMENT), any(), eq("tester")))
                .thenReturn(UUID.randomUUID());
        when(jdbcTemplate.update(anyString(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1);

        SimExperimentDesignService service =
                new SimExperimentDesignService(jdbcTemplate, new ObjectMapper(), jobService, modelService, testBindings());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("method", "GRID");
        body.put("primaryKpi", "sojourn.mean");
        body.put("factors", List.of(Map.of(
                "parameterName", "serversCount",
                "levels", List.of(1.0, 2.0)
        )));
        // Omit baseSeed/searchSeed — enqueue must materialize them before plan_json write.
        service.queueOptimizer(modelPath, body, "tester");

        ArgumentCaptor<Object> planJsonCaptor = ArgumentCaptor.forClass(Object.class);
        verify(jdbcTemplate).update(
                anyString(),
                any(),
                eq(modelPath),
                any(),
                eq("QUEUED"),
                planJsonCaptor.capture(),
                any(),
                eq("tester"),
                any()
        );
        @SuppressWarnings("unchecked")
        Map<String, Object> plan = new ObjectMapper().readValue(
                String.valueOf(planJsonCaptor.getValue()),
                Map.class
        );
        @SuppressWarnings("unchecked")
        Map<String, Object> storedReq = (Map<String, Object>) plan.get("optimizerRequest");
        assertThat(storedReq.get("baseSeed")).isInstanceOf(Number.class);
        assertThat(storedReq.get("searchSeed")).isInstanceOf(Number.class);
        assertThat(((Number) storedReq.get("baseSeed")).longValue())
                .isEqualTo(((Number) storedReq.get("searchSeed")).longValue());
    }

    @Test
    void validateOptimizerRequestRejectsOversizeGrid() {
        List<Double> levels = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            levels.add((double) i);
        }
        OptimizerApi.OptimizationRequest request = OptimizerApi.OptimizationRequest.fromMap(Map.of(
                "method", "GRID",
                "primaryKpi", "sojourn.mean",
                "factors", List.of(
                        Map.of("parameterName", "a", "levels", levels),
                        Map.of("parameterName", "b", "levels", levels)
                )
        ));
        assertThatThrownBy(() -> SimExperimentDesignService.validateOptimizerRequest(request))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("GRID cell count");
        // Sanity: helper used by enqueue validates the same product.
        assertThatThrownBy(() -> OptimizerApi.validateGridCellCount(List.of(
                new ExperimentFactor("a", levels),
                new ExperimentFactor("b", levels)
        ))).isInstanceOf(IllegalArgumentException.class);
    }

    static CompiledSimModel compileMm(int servers, double arrival, double service, long horizonMin) {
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

    private static SimTwinBindingService testBindings() {
        var bindings = org.mockito.Mockito.mock(SimTwinBindingService.class);
        org.mockito.Mockito.when(bindings.resolveBindings(org.mockito.ArgumentMatchers.anyMap(), org.mockito.ArgumentMatchers.anyString()))
                .thenReturn(new SimTwinBindingService.ResolvedBindings(java.util.Map.of(), java.util.Map.of(), java.util.List.of()));
        return bindings;
    }
}
