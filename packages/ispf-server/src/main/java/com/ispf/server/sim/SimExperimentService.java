package com.ispf.server.sim;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.SimResults;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.platform.PlatformJobService;
import tools.jackson.databind.ObjectMapper;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

@Service
public class SimExperimentService {

    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;
    private final PlatformJobService jobService;
    private final SimModelService modelService;
    private final ObjectManager objectManager;

    public SimExperimentService(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            PlatformJobService jobService,
            SimModelService modelService,
            ObjectManager objectManager
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.jobService = jobService;
        this.modelService = modelService;
        this.objectManager = objectManager;
    }

    @Transactional
    public Map<String, Object> createAndQueueRun(
            String modelPath,
            Map<String, Double> params,
            Long seed,
            String createdBy,
            boolean async
    ) {
        modelService.ensureSimModelStructure(modelPath);
        UUID experimentId = UUID.randomUUID();
        UUID runId = UUID.randomUUID();
        Instant now = Instant.now();
        long masterSeed = seed != null ? seed : now.toEpochMilli();
        jdbcTemplate.update(
                """
                        INSERT INTO sim_experiments
                            (experiment_id, model_path, name, status, plan_json, created_at, created_by, updated_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                experimentId,
                modelPath,
                "run-" + runId,
                "QUEUED",
                writeJson(Map.of("type", "single", "params", params != null ? params : Map.of(), "seed", masterSeed)),
                Timestamp.from(now),
                createdBy,
                Timestamp.from(now)
        );
        jdbcTemplate.update(
                """
                        INSERT INTO sim_runs
                            (run_id, experiment_id, model_path, master_seed, status, params_json, created_at, created_by)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """,
                runId,
                experimentId,
                modelPath,
                masterSeed,
                "QUEUED",
                writeJson(params != null ? params : Map.of()),
                Timestamp.from(now),
                createdBy
        );

        if (!async) {
            SimResults results = runInline(modelPath, params, masterSeed, new AtomicBoolean(false));
            completeRun(runId, null, results, null);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("experimentId", experimentId.toString());
            out.put("runId", runId.toString());
            out.put("status", "COMPLETED");
            out.put("results", results.toMap());
            publishHubProgress(modelPath, 100, "completed");
            return out;
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("modelPath", modelPath);
        payload.put("runId", runId.toString());
        payload.put("experimentId", experimentId.toString());
        payload.put("seed", masterSeed);
        payload.put("params", params != null ? params : Map.of());
        UUID jobId = jobService.submit(PlatformJobService.TYPE_SIM_RUN, payload, createdBy);
        jdbcTemplate.update("UPDATE sim_runs SET job_id = ? WHERE run_id = ?", jobId, runId);
        publishHubProgress(modelPath, 0, "queued");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("experimentId", experimentId.toString());
        out.put("runId", runId.toString());
        out.put("jobId", jobId.toString());
        out.put("status", "QUEUED");
        return out;
    }

    public SimResults runInline(String modelPath, Map<String, Double> params, long seed, AtomicBoolean cancel) {
        CompiledSimModel compiled = modelService.compilePath(modelPath);
        return compiled.run(seed, params, Map.of(), cancel);
    }

    @Transactional
    public void completeRun(UUID runId, UUID jobId, SimResults results, String error) {
        Instant now = Instant.now();
        if (error != null) {
            jdbcTemplate.update(
                    """
                            UPDATE sim_runs
                            SET status = ?, error_message = ?, completed_at = ?, job_id = COALESCE(?, job_id)
                            WHERE run_id = ?
                            """,
                    "FAILED",
                    error,
                    Timestamp.from(now),
                    jobId,
                    runId
            );
            return;
        }
        jdbcTemplate.update(
                """
                        UPDATE sim_runs
                        SET status = ?, model_sha256 = ?, kpi_json = ?, entity_stats_json = ?, results_hash = ?,
                            completed_at = ?, started_at = COALESCE(started_at, ?), job_id = COALESCE(?, job_id)
                        WHERE run_id = ?
                        """,
                "COMPLETED",
                results.modelSha256(),
                writeJson(results.kpi()),
                writeJson(results.entityStats()),
                results.resultsHash(),
                Timestamp.from(now),
                Timestamp.from(now),
                jobId,
                runId
        );
        jdbcTemplate.update(
                """
                        UPDATE sim_experiments SET status = ?, updated_at = ?
                        WHERE experiment_id = (SELECT experiment_id FROM sim_runs WHERE run_id = ?)
                        """,
                "COMPLETED",
                Timestamp.from(now),
                runId
        );
    }

    public Map<String, Object> getRun(UUID runId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                """
                        SELECT run_id, experiment_id, job_id, model_path, model_sha256, master_seed, status,
                               params_json, kpi_json, entity_stats_json, results_hash, error_message,
                               created_at, started_at, completed_at, created_by
                        FROM sim_runs WHERE run_id = ?
                        """,
                runId
        );
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Unknown run: " + runId);
        }
        return rows.getFirst();
    }

    @Transactional
    public boolean cancelRun(UUID runId) {
        Map<String, Object> run = getRun(runId);
        Object jobId = run.get("job_id");
        if (jobId != null) {
            UUID id = UUID.fromString(String.valueOf(jobId));
            jobService.requestCancel(id);
            return true;
        }
        jdbcTemplate.update("UPDATE sim_runs SET status = ? WHERE run_id = ? AND status = ?",
                "CANCELLED", runId, "QUEUED");
        return true;
    }

    public byte[] exportRunExcel(UUID runId) {
        Map<String, Object> run = getRun(runId);
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet kpi = wb.createSheet("KPI");
            Row h = kpi.createRow(0);
            h.createCell(0).setCellValue("metric");
            h.createCell(1).setCellValue("value");
            Map<String, Object> kpiMap = readJsonMap(String.valueOf(run.getOrDefault("kpi_json", "{}")));
            int row = 1;
            for (var e : kpiMap.entrySet()) {
                Row r = kpi.createRow(row++);
                r.createCell(0).setCellValue(e.getKey());
                r.createCell(1).setCellValue(String.valueOf(e.getValue()));
            }
            Sheet ent = wb.createSheet("EntityStats");
            Row eh = ent.createRow(0);
            eh.createCell(0).setCellValue("key");
            eh.createCell(1).setCellValue("value");
            Map<String, Object> entity = readJsonMap(String.valueOf(run.getOrDefault("entity_stats_json", "{}")));
            int er = 1;
            for (var e : entity.entrySet()) {
                Row r = ent.createRow(er++);
                r.createCell(0).setCellValue(e.getKey());
                r.createCell(1).setCellValue(String.valueOf(e.getValue()));
            }
            wb.write(out);
            return out.toByteArray();
        } catch (Exception ex) {
            throw new IllegalStateException("Excel export failed", ex);
        }
    }

    public void publishHubProgress(String modelPath, double pct, String message) {
        // Best-effort: write progress onto model variables if present (visible via /ws/objects).
        try {
            if (objectManager.tree().findByPath(modelPath).isEmpty()) {
                return;
            }
            DataSchema schema = DataSchema.builder("stringValue").field("value", FieldType.STRING).build();
            objectManager.setVariableValue(
                    modelPath,
                    "runProgressPct",
                    DataRecord.single(schema, Map.of("value", String.valueOf(pct)))
            );
            DataSchema s2 = DataSchema.builder("stringValue").field("value", FieldType.STRING).build();
            objectManager.setVariableValue(
                    modelPath,
                    "runProgressMessage",
                    DataRecord.single(s2, Map.of("value", message != null ? message : ""))
            );
        } catch (Exception ignored) {
            // progress vars may not exist yet on older objects
        }
    }

    private String writeJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private Map<String, Object> readJsonMap(String json) {
        try {
            return objectMapper.readValue(json, new tools.jackson.core.type.TypeReference<>() {
            });
        } catch (Exception ex) {
            return Map.of();
        }
    }
}
