package com.ispf.server.api;

import com.ispf.plugin.sim.engine.RunControl;
import com.ispf.server.security.acl.ObjectAccessService;
import com.ispf.server.sim.SimExperimentDesignService;
import com.ispf.server.sim.SimExperimentService;
import com.ispf.server.sim.SimModelService;
import com.ispf.server.sim.SimRunAccessGuard;
import com.ispf.server.sim.SimRunSessionRegistry;
import com.ispf.server.sim.SimTwinService;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SimControllerAclTest {

    private static final String MODEL = "root.platform.sim-models.demo";
    private static final String CLOSED = "root.platform.sim-models.secret";

    private SimModelService modelService;
    private SimExperimentService experimentService;
    private SimExperimentDesignService experimentDesignService;
    private SimTwinService twinService;
    private ObjectAccessService objectAccessService;
    private SimRunSessionRegistry sessionRegistry;
    private SimController controller;
    private Authentication operator;

    @BeforeEach
    void setUp() {
        modelService = mock(SimModelService.class);
        experimentService = mock(SimExperimentService.class);
        experimentDesignService = mock(SimExperimentDesignService.class);
        twinService = mock(SimTwinService.class);
        objectAccessService = mock(ObjectAccessService.class);
        sessionRegistry = mock(SimRunSessionRegistry.class);
        SimRunAccessGuard runAccessGuard = new SimRunAccessGuard(experimentService, objectAccessService);
        controller = new SimController(
                modelService,
                experimentService,
                experimentDesignService,
                twinService,
                objectAccessService,
                sessionRegistry,
                runAccessGuard);
        operator = new UsernamePasswordAuthenticationToken("operator", "n/a", List.of());
    }

    @Test
    void getModelDeniesWhenCallerCannotRead() {
        denyRead(CLOSED);
        assertForbidden(() -> controller.getModel(CLOSED, operator));
        verify(modelService, never()).getModelDocument(any());
    }

    @Test
    void saveModelDeniesWhenCallerCannotWrite() {
        denyWrite(CLOSED);
        assertForbidden(() -> controller.saveModel(CLOSED, Map.of("format", "sim-model-v1"), operator));
        verify(modelService, never()).saveModelDocument(any(), any());
    }

    @Test
    void createModelRequiresWriteOnSimModelsRoot() {
        denyWrite(SimModelService.SIM_MODELS_ROOT);
        assertForbidden(() -> controller.createModel(
                new SimController.CreateModelRequest("x", "X", null, Map.of()), operator));
        verify(modelService, never()).createModel(any(), any(), any());
    }

    @Test
    void startExperimentRequiresWrite() {
        denyWrite(CLOSED);
        assertForbidden(() -> controller.startExperiment(
                new SimController.StartExperimentRequest(CLOSED, Map.of(), 1L, true), operator));
        verify(experimentService, never()).createAndQueueRun(any(), any(), any(), any(), any(Boolean.class));
    }

    @Test
    void startExperimentRejectsAsyncFalse() {
        assertThatThrownBy(() -> controller.startExperiment(
                new SimController.StartExperimentRequest(MODEL, Map.of(), 1L, false), operator))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        verify(experimentService, never()).createAndQueueRun(any(), any(), any(), any(), any(Boolean.class));
    }

    @Test
    void startExperimentMapsBadParamsTo400() {
        when(experimentService.createAndQueueRun(eq(MODEL), any(), any(), any(), eq(true)))
                .thenThrow(new IllegalArgumentException("Parameter 'bad' must be numeric, got: x"));
        assertThatThrownBy(() -> controller.startExperiment(
                new SimController.StartExperimentRequest(MODEL, Map.of(), 1L, true), operator))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> {
                    ResponseStatusException rse = (ResponseStatusException) ex;
                    assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(rse.getReason()).contains("bad");
                });
    }

    @Test
    void getRunChecksAclOnModelPathFromRow() {
        UUID runId = UUID.randomUUID();
        when(experimentService.modelPathOfRun(runId)).thenReturn(CLOSED);
        denyRead(CLOSED);
        assertForbidden(() -> controller.getRun(runId, operator));
        verify(experimentService, never()).getRun(any());
    }

    @Test
    void cancelRequiresWriteOnModelPath() {
        UUID runId = UUID.randomUUID();
        when(experimentService.modelPathOfRun(runId)).thenReturn(CLOSED);
        denyWrite(CLOSED);
        assertForbidden(() -> controller.cancel(runId, operator));
        verify(experimentService, never()).cancelRun(any());
    }

    @Test
    void pauseRequiresWriteOnModelPath() {
        UUID runId = UUID.randomUUID();
        when(experimentService.modelPathOfRun(runId)).thenReturn(CLOSED);
        denyWrite(CLOSED);
        assertForbidden(() -> controller.pause(runId, operator));
        verify(sessionRegistry, never()).get(any());
    }

    @Test
    void resumeRequiresWriteOnModelPath() {
        UUID runId = UUID.randomUUID();
        when(experimentService.modelPathOfRun(runId)).thenReturn(CLOSED);
        denyWrite(CLOSED);
        assertForbidden(() -> controller.resume(runId, operator));
        verify(sessionRegistry, never()).get(any());
    }

    @Test
    void speedRequiresWriteOnModelPath() {
        UUID runId = UUID.randomUUID();
        when(experimentService.modelPathOfRun(runId)).thenReturn(CLOSED);
        denyWrite(CLOSED);
        assertForbidden(() -> controller.setSpeed(runId, new SimController.SpeedRequest(2.0), operator));
        verify(sessionRegistry, never()).get(any());
    }

    @Test
    void inspectRequiresWriteOnModelPath() {
        UUID runId = UUID.randomUUID();
        when(experimentService.modelPathOfRun(runId)).thenReturn(CLOSED);
        denyWrite(CLOSED);
        assertForbidden(() -> controller.setInspect(runId, new SimController.InspectRequest(1), operator));
        verify(sessionRegistry, never()).get(any());
    }

    @Test
    void getControlRequiresReadOnModelPath() {
        UUID runId = UUID.randomUUID();
        when(experimentService.modelPathOfRun(runId)).thenReturn(CLOSED);
        denyRead(CLOSED);
        assertForbidden(() -> controller.getControl(runId, operator));
        verify(sessionRegistry, never()).statusOrInactive(any());
    }

    @Test
    void pauseUsesActiveSessionWhenWriteAllowed() {
        UUID runId = UUID.randomUUID();
        when(experimentService.modelPathOfRun(runId)).thenReturn(MODEL);
        RunControl control = new RunControl();
        when(sessionRegistry.get(runId)).thenReturn(Optional.of(control));
        when(sessionRegistry.statusOrInactive(runId)).thenReturn(Map.of("active", true, "paused", true));
        Map<String, Object> out = controller.pause(runId, operator);
        assertThat(control.isPaused()).isTrue();
        assertThat(out.get("active")).isEqualTo(true);
        verify(objectAccessService).requireWrite(MODEL, operator);
    }

    @Test
    void exportChecksAclOnModelPathFromRow() {
        UUID runId = UUID.randomUUID();
        when(experimentService.modelPathOfRun(runId)).thenReturn(CLOSED);
        denyRead(CLOSED);
        assertForbidden(() -> controller.exportXlsx(runId, operator));
        verify(experimentService, never()).exportRunExcel(any());
    }

    @Test
    void getExperimentReturns404WhenMissing() {
        UUID id = UUID.randomUUID();
        when(experimentDesignService.getExperiment(id))
                .thenThrow(new IllegalArgumentException("Unknown experiment: " + id));
        assertThatThrownBy(() -> controller.getExperiment(id, operator))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> {
                    ResponseStatusException rse = (ResponseStatusException) ex;
                    assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                });
    }

    @Test
    void startMonteCarloRequiresWrite() {
        denyWrite(CLOSED);
        assertForbidden(() -> controller.startMonteCarlo(
                new SimController.MonteCarloExperimentRequest(
                        CLOSED, null, null, null, null, null, null, null, null, null, null, null, null),
                operator));
        verify(experimentDesignService, never()).queueMonteCarlo(any(), any(), any());
    }

    @Test
    void startSensitivityRequiresWrite() {
        denyWrite(CLOSED);
        assertForbidden(() -> controller.startSensitivity(
                new SimController.SensitivityExperimentRequest(
                        CLOSED, null, null, null, null, 3, null, List.of(), null),
                operator));
        verify(experimentDesignService, never()).queueSensitivity(any(), any(), any());
    }

    @Test
    void startCrnCompareRequiresWrite() {
        denyWrite(CLOSED);
        assertForbidden(() -> controller.startCrnCompare(
                new SimController.CrnCompareExperimentRequest(
                        CLOSED, null, null, Map.of(), Map.of(), null, "sojourn.mean", 5, null, null),
                operator));
        verify(experimentDesignService, never()).queueCrnCompare(any(), any(), any());
    }

    @Test
    void getExperimentRequiresReadOnModelPath() {
        UUID id = UUID.randomUUID();
        when(experimentDesignService.getExperiment(id))
                .thenReturn(Map.of("model_path", CLOSED));
        denyRead(CLOSED);
        assertForbidden(() -> controller.getExperiment(id, operator));
    }

    @Test
    void optimizerRequiresModelPathAndWrite() {
        denyWrite(CLOSED);
        assertForbidden(() -> controller.optimizerPlan(Map.of("modelPath", CLOSED, "method", "GRID"), operator));
        verify(experimentDesignService, never()).queueOptimizer(any(), any(), any());
        verify(modelService, never()).compilePath(any());
    }

    @Test
    void optimizerRejectsMissingModelPath() {
        assertThatThrownBy(() -> controller.optimizerPlan(Map.of("method", "GRID"), operator))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void calibrationRequiresWriteWhenModelPathPresent() {
        denyWrite(CLOSED);
        assertForbidden(() -> controller.calibration(Map.of("modelPath", CLOSED), operator));
    }

    @Test
    void sdCalibrationRequiresAuthentication() {
        assertThatThrownBy(() -> controller.sdCalibration(
                Map.of("series", List.of(Map.of("t", 0.0, "y", 1.0))), null))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void sdCalibrationRejectsModelPathAndGarbage() {
        assertThatThrownBy(() -> controller.sdCalibration(
                Map.of("series", List.of(Map.of("t", 0.0, "y", 1.0)), "modelPath", MODEL), operator))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);

        assertThatThrownBy(() -> controller.sdCalibration(Map.of("series", "nope"), operator))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);

        assertThatThrownBy(() -> controller.sdCalibration(Map.of(
                "series", List.of(Map.of("t", 0.0, "y", 1.0), Map.of("t", 1.0, "y", 1.1)),
                "stepMinutes", 1e-9
        ), operator))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void twinRollingHorizonMapsUnknownCollisionModeToBadRequest() {
        assertThatThrownBy(() -> SimTwinService.resolveCollisionMode(
                Map.of("warmStartCollision", "NOPE")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("warmStartCollision");

        when(twinService.runRollingHorizon(any())).thenThrow(
                new IllegalArgumentException("unknown warmStartCollision 'NOPE'"));
        assertThatThrownBy(() -> controller.twinRollingHorizon(
                Map.of(
                        "document", Map.of("format", "sim-model-v1"),
                        "plan", Map.of("windows", List.of(Map.of("durationMinutes", 1))),
                        "warmStartCollision", "NOPE"
                ),
                operator))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void twinMapRequiresReadWhenModelPathPresent() {
        denyRead(CLOSED);
        assertForbidden(() -> controller.twinMapLiveState(
                Map.of("modelPath", CLOSED, "mapping", Map.of(), "snapshot", Map.of()), operator));
        verify(twinService, never()).mapLiveState(any());
    }

    @Test
    void twinRollingHorizonRequiresWriteWhenModelPathPresent() {
        denyWrite(CLOSED);
        assertForbidden(() -> controller.twinRollingHorizon(
                Map.of("modelPath", CLOSED, "plan", Map.of("windows", List.of())), operator));
        verify(twinService, never()).runRollingHorizon(any());
    }

    @Test
    void twinPlanFactRequiresAuthentication() {
        assertThatThrownBy(() -> controller.twinPlanFact(
                Map.of("forecast", List.of(), "fact", List.of()), null))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        verify(twinService, never()).comparePlanFact(any());
    }

    @Test
    void twinPullRequiresReadWhenModelPathPresent() {
        denyRead(CLOSED);
        assertForbidden(() -> controller.twinPullObjectTree(
                Map.of("modelPath", CLOSED, "selectors", List.of()), operator));
        verify(twinService, never()).pullObjectTree(any(), any());
    }

    @Test
    void twinBindRequiresWriteWhenModelPathPresent() {
        denyWrite(CLOSED);
        assertForbidden(() -> controller.twinBindTree(
                Map.of("modelPath", CLOSED, "run", false), operator));
        verify(twinService, never()).bindAndRun(any(), any());
    }

    @Test
    void twinWriteBackRequiresWriteWhenModelPathPresent() {
        denyWrite(CLOSED);
        assertForbidden(() -> controller.twinWriteBack(
                Map.of("modelPath", CLOSED, "writeBack", Map.of("enabled", true)), operator));
        verify(twinService, never()).writeBack(any(), any());
    }

    @Test
    void allowedGetModelReadsDocument() {
        when(modelService.getModelDocument(MODEL)).thenReturn(Map.of("format", "sim-model-v1"));
        Map<String, Object> out = controller.getModel(MODEL, operator);
        assertThat(out.get("path")).isEqualTo(MODEL);
        verify(objectAccessService).requireRead(MODEL, operator);
        verify(modelService).getModelDocument(MODEL);
    }

    private void denyRead(String path) {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Read access denied for " + path))
                .when(objectAccessService)
                .requireRead(eq(path), any());
    }

    private void denyWrite(String path) {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Write access denied for " + path))
                .when(objectAccessService)
                .requireWrite(eq(path), any());
    }

    private static void assertForbidden(ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOf(ResponseStatusException.class)
                .extracting(exception -> ((ResponseStatusException) exception).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
    }
}
