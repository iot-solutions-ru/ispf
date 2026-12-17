package com.ispf.server.sim;

import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.SimResults;
import com.ispf.server.platform.PlatformJobService;
import com.ispf.server.spi.PlatformJobExecutor;
import com.ispf.server.spi.SimObjectAccess;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.anyBoolean;
import static org.mockito.Mockito.anyLong;
import static org.mockito.Mockito.anyString;
import static org.mockito.Mockito.eq;
import static org.mockito.Mockito.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class SimRunConsistencyTest {
    @Test
    void cancellationBetweenLastPollAndCommitCannotPublish() {
        var db = new JdbcTemplate(new DriverManagerDataSource(
                "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", ""));
        db.execute("""
                CREATE TABLE sim_runs(run_id UUID, experiment_id UUID, status VARCHAR, job_id UUID,
                    started_at TIMESTAMP, completed_at TIMESTAMP, input_snapshot_json VARCHAR,
                    model_sha256 VARCHAR, kpi_json VARCHAR, entity_stats_json VARCHAR, results_hash VARCHAR,
                    error_message VARCHAR)
                """);
        db.execute("CREATE TABLE sim_experiments(experiment_id UUID, status VARCHAR, updated_at TIMESTAMP)");
        UUID run = UUID.randomUUID(), job = UUID.randomUUID(), exp = UUID.randomUUID();
        var mapper = new ObjectMapper();
        String path = "root.platform.sim-models.demo";
        var snapshot = new SimInputs(path, "2026-01-01T00:00:00Z", "tree", Map.of("id", "pinned"),
                Map.of("rate", 2d), Map.of("initial", 80), List.of(), List.of(), 0);
        db.update("INSERT INTO sim_runs(run_id, experiment_id, status, input_snapshot_json) VALUES (?,?,'QUEUED',?)",
                run, exp, mapper.writeValueAsString(snapshot));
        db.update("INSERT INTO sim_experiments(experiment_id,status) VALUES (?,'QUEUED')", exp);
        var jobs = mock(PlatformJobService.class);
        when(jobs.lockOwnedRun(eq(job), anyBoolean())).thenReturn(true);
        var models = mock(SimModelService.class);
        var compiled = mock(CompiledSimModel.class);
        when(models.compileDocument(snapshot.document())).thenReturn(compiled);
        when(compiled.run(anyLong(), eq(snapshot.params()), any(), any(), any(), isNull(), isNull()))
                .thenReturn(new SimResults(1, 10, 5, Map.of("W", 1.25), Map.of(), Map.of(), List.of(), "demo"));
        var service = new SimExperimentService(db, mapper, jobs, models,
                mock(SimObjectAccess.class), mock(SimTwinBindingService.class));
        var mirror = mock(SimRunResultMirror.class);
        var writes = mock(SimWriteBackService.class);
        var events = mock(SimRunEventPublisher.class);
        var executor = new SimRunJobExecutor(service, models, writes, mirror, events, jobs,
                new SimRunSessionRegistry(db));
        when(jobs.isCancelRequested(job)).thenAnswer(invocation -> {
            db.update("UPDATE sim_runs SET status='CANCELLED' WHERE run_id=?", run);
            return false;
        }).thenReturn(true);
        var out = executor.execute(new PlatformJobExecutor.JobRequest(job, "sim_run",
                Map.of("modelPath", path, "runId", run.toString())));
        assertThat(out.get("status")).isEqualTo("CANCELLED");
        assertThat(db.queryForObject("SELECT status FROM sim_experiments", String.class)).isEqualTo("CANCELLED");
        verify(models, never()).getModelDocument(anyString());
        verify(compiled).run(anyLong(), eq(snapshot.params()), any(), any(), any(), isNull(), isNull());
        verify(mirror).mirrorCancelled(path, run);
        verifyNoMoreInteractions(mirror);
        verifyNoInteractions(writes, events);
    }

    @Test
    void missingForecastKeyCannotSelectAnotherMetric() {
        var document = Map.<String, Object>of("outputs", Map.of("forecastKpi", "wait"));
        assertThat(SimRunResultMirror.forecastKey(document, Map.of("throughput", 5d))).isEqualTo("wait");
        assertThat(SimRunResultMirror.forecastKey(Map.of(), Map.of("arbitrary", 5d))).isEmpty();
    }
}
