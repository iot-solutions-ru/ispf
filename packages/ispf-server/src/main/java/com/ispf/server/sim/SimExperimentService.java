package com.ispf.server.sim;

import com.ispf.core.model.DataRecord;
import com.ispf.core.model.DataSchema;
import com.ispf.core.model.FieldType;
import com.ispf.plugin.sim.engine.CompiledSimModel;
import com.ispf.plugin.sim.engine.RunControl;
import com.ispf.plugin.sim.engine.SimResults;
import com.ispf.server.platform.PlatformJobService;
import com.ispf.server.spi.SimObjectAccess;
import tools.jackson.databind.ObjectMapper;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.context.annotation.Lazy;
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
    private final SimObjectAccess simObjectAccess;
    private final SimTwinBindingService bindingService;

    public SimExperimentService(
            JdbcTemplate jdbcTemplate,
            ObjectMapper objectMapper,
            PlatformJobService jobService,
            SimModelService modelService,
            SimObjectAccess simObjectAccess,
            // Break cycle: functionService → simRun → experiment → bindings → OQ → platformRef → functionService
            @Lazy SimTwinBindingService bindingService
    ) {
        this.jdbcTemplate = jdbcTemplate;
        this.objectMapper = objectMapper;
        this.jobService = jobService;
        this.modelService = modelService;
        this.simObjectAccess = simObjectAccess;
        this.bindingService = bindingService;
    }

    @Transactional
    public Map<String, Object> createAndQueueRun(
            String modelPath,
            Map<String, Double> params,
            Long seed,
            String createdBy,
            boolean async
    ) {
        return createAndQueueRun(modelPath, params, seed, createdBy, async, null, null);
    }

    /**
     * @param horizonMinutes optional run length in model minutes (overrides the compiled horizon)
     * @param timeOriginMinutes optional model-time origin so rolling windows keep calendar alignment
     */
    public Map<String, Object> createAndQueueRun(
            String modelPath,
            Map<String, Double> params,
            Long seed,
            String createdBy,
            boolean async,
            Double horizonMinutes,
            Double timeOriginMinutes
    ) {
        SimInputs inputs = SimInputs.capture(modelPath, modelService, bindingService, params);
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
            // Kept for internal/tests only: must not be called from REST inside @Transactional.
            // Callers that need sync must invoke runInline outside a transaction boundary.
            throw new IllegalArgumentException(
                    "async=false is not supported via createAndQueueRun; use platform_jobs or runInline outside a transaction"
            );
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("modelPath", modelPath);
        payload.put("runId", runId.toString());
        payload.put("experimentId", experimentId.toString());
        payload.put("seed", masterSeed);
        payload.put("params", params != null ? params : Map.of());
        if (horizonMinutes != null) {
            payload.put("horizonMinutes", horizonMinutes);
        }
        if (timeOriginMinutes != null) {
            payload.put("timeOriginMinutes", timeOriginMinutes);
        }
        UUID jobId = jobService.submit(PlatformJobService.TYPE_SIM_RUN, payload, createdBy);
        jdbcTemplate.update("UPDATE sim_runs SET job_id = ? WHERE run_id = ?", jobId, runId);
        jdbcTemplate.update("UPDATE sim_runs SET input_snapshot_json = ? WHERE run_id = ?", writeJson(inputs), runId);
        publishHubProgress(modelPath, 0, "queued");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("experimentId", experimentId.toString());
        out.put("runId", runId.toString());
        out.put("jobId", jobId.toString());
        out.put("status", "QUEUED");
        return out;
    }

    public SimResults runInline(String modelPath, Map<String, Double> params, long seed, AtomicBoolean cancel) {
        return runInline(modelPath, params, seed, cancel, null);
    }

    public SimResults runInline(
            String modelPath,
            Map<String, Double> params,
            long seed,
            AtomicBoolean cancel,
            RunControl runControl
    ) {
        SimInputs inputs = SimInputs.capture(modelPath, modelService, bindingService, params);
        CompiledSimModel compiled = modelService.compileDocument(inputs.expandedDocument());
        return compiled.run(seed, inputs.params(), new LinkedHashMap<>(inputs.initState()), cancel, runControl);
    }

    SimInputs inputsForRun(UUID runId, String path, Map<String, Double> params) {
        String json = jdbcTemplate.queryForObject("SELECT input_snapshot_json FROM sim_runs WHERE run_id = ?",
                String.class, runId);
        if (json != null && !json.isBlank()) {
            SimInputs saved = objectMapper.readValue(json, SimInputs.class);
            if (saved.document() != null) {
                if (!path.equals(saved.modelPath())) {
                    throw new IllegalStateException("Run snapshot belongs to another model");
                }
                return saved;
            }
        }
        // Jobs queued by a version predating pinned model documents.
        SimInputs inputs = SimInputs.capture(path, modelService, bindingService, params);
        jdbcTemplate.update("UPDATE sim_runs SET input_snapshot_json = ? WHERE run_id = ?", writeJson(inputs), runId);
        return inputs;
    }

    @Transactional
    public boolean markRunRunning(UUID runId, UUID jobId) {
        if (!jobService.lockOwnedRun(jobId, false)) {
            return false;
        }
        Instant now = Instant.now();
        int updated = jdbcTemplate.update(
                """
                        UPDATE sim_runs
                        SET status = ?, started_at = COALESCE(started_at, ?), job_id = COALESCE(?, job_id)
                        WHERE run_id = ? AND status IN (?, ?)
                        """,
                "RUNNING",
                Timestamp.from(now),
                jobId,
                runId,
                "QUEUED",
                "RUNNING"
        );
        if (updated == 0) {
            return false;
        }
        jdbcTemplate.update(
                """
                        UPDATE sim_experiments SET status = ?, updated_at = ?
                        WHERE experiment_id = (SELECT experiment_id FROM sim_runs WHERE run_id = ?)
                        """,
                "RUNNING",
                Timestamp.from(now),
                runId
        );
        return true;
    }

    @Transactional
    public boolean completeRun(UUID runId, UUID jobId, SimResults results, String error) {
        Instant now = Instant.now();
        boolean cancelled = "cancelled".equalsIgnoreCase(error);
        if (!jobService.lockOwnedRun(jobId, cancelled)) {
            return false;
        }
        if (error != null) {
            int updated;
            if (cancelled) {
                updated = jdbcTemplate.update(
                        """
                                UPDATE sim_runs
                                SET status = ?, error_message = ?, completed_at = ?, job_id = COALESCE(?, job_id)
                                WHERE run_id = ? AND status IN (?, ?, ?) AND completed_at IS NULL
                                """,
                        "CANCELLED",
                        error,
                        Timestamp.from(now),
                        jobId,
                        runId,
                        "QUEUED",
                        "RUNNING",
                        "CANCELLED"
                );
                // Only flip the experiment when this call actually cancelled a live/queued run
                // (do not overwrite COMPLETED when a late cancel completes).
                if (updated > 0) {
                    jdbcTemplate.update(
                            """
                                    UPDATE sim_experiments SET status = ?, updated_at = ?
                                    WHERE experiment_id = (SELECT experiment_id FROM sim_runs WHERE run_id = ?)
                                      AND status NOT IN (?, ?)
                                    """,
                            "CANCELLED",
                            Timestamp.from(now),
                            runId,
                            "COMPLETED",
                            "FAILED"
                    );
                }
            } else {
                // Do not overwrite an already-CANCELLED run with FAILED.
                updated = jdbcTemplate.update(
                        """
                                UPDATE sim_runs
                                SET status = ?, error_message = ?, completed_at = ?, job_id = COALESCE(?, job_id)
                                WHERE run_id = ? AND status IN (?, ?)
                                """,
                        "FAILED",
                        error,
                        Timestamp.from(now),
                        jobId,
                        runId,
                        "QUEUED",
                        "RUNNING"
                );
                if (updated > 0) {
                    jdbcTemplate.update(
                            """
                                    UPDATE sim_experiments SET status = ?, updated_at = ?
                                    WHERE experiment_id = (SELECT experiment_id FROM sim_runs WHERE run_id = ?)
                                      AND status NOT IN (?, ?)
                                    """,
                            "FAILED",
                            Timestamp.from(now),
                            runId,
                            "CANCELLED",
                            "COMPLETED"
                    );
                }
            }
            return updated > 0;
        }
        // Success must not resurrect a CANCELLED run.
        int updated = jdbcTemplate.update(
                """
                        UPDATE sim_runs
                        SET status = ?, model_sha256 = ?, kpi_json = ?, entity_stats_json = ?, results_hash = ?,
                            completed_at = ?, started_at = COALESCE(started_at, ?), job_id = COALESCE(?, job_id)
                        WHERE run_id = ? AND status IN (?, ?)
                        """,
                "COMPLETED",
                results.modelSha256(),
                writeJson(results.kpi()),
                writeJson(results.entityStats()),
                results.resultsHash(),
                Timestamp.from(now),
                Timestamp.from(now),
                jobId,
                runId,
                "QUEUED",
                "RUNNING"
        );
        if (updated > 0) {
            jdbcTemplate.update(
                    """
                            UPDATE sim_experiments SET status = ?, updated_at = ?
                            WHERE experiment_id = (SELECT experiment_id FROM sim_runs WHERE run_id = ?)
                              AND status <> ?
                            """,
                    "COMPLETED",
                    Timestamp.from(now),
                    runId,
                    "CANCELLED"
            );
        }
        return updated > 0;
    }

    public Map<String, Object> getRun(UUID runId) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                """
                        SELECT run_id, experiment_id, job_id, model_path, model_sha256, master_seed, status,
                               params_json, kpi_json, entity_stats_json, results_hash, error_message,
                               input_snapshot_json, created_at, started_at, completed_at, created_by
                        FROM sim_runs WHERE run_id = ?
                        """,
                runId
        );
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("Unknown run: " + runId);
        }
        return rows.getFirst();
    }

    public String modelPathOfRun(UUID runId) {
        Object path = getRun(runId).get("model_path");
        if (path == null || String.valueOf(path).isBlank()) {
            throw new IllegalArgumentException("Run has no model_path: " + runId);
        }
        return String.valueOf(path);
    }

    @Transactional
    public boolean cancelRun(UUID runId) {
        Map<String, Object> run = getRun(runId);
        String status = String.valueOf(run.getOrDefault("status", ""));
        if ("COMPLETED".equals(status) || "FAILED".equals(status) || "CANCELLED".equals(status)) {
            return false;
        }
        Object jobId = run.get("job_id");
        if (jobId != null) {
            UUID id = UUID.fromString(String.valueOf(jobId));
            boolean requested = jobService.requestCancel(id);
            if (requested) {
                jdbcTemplate.update(
                        "UPDATE sim_runs SET status = ? WHERE run_id = ? AND status IN (?, ?)",
                        "CANCELLED", runId, "QUEUED", "RUNNING"
                );
            }
            return requested;
        }
        int updated = jdbcTemplate.update(
                "UPDATE sim_runs SET status = ? WHERE run_id = ? AND status = ?",
                "CANCELLED", runId, "QUEUED"
        );
        return updated > 0;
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
                if ("entities".equals(e.getKey()) || "zoneTrace".equals(e.getKey())) {
                    continue;
                }
                Row r = ent.createRow(er++);
                r.createCell(0).setCellValue(e.getKey());
                r.createCell(1).setCellValue(String.valueOf(e.getValue()));
            }
            Sheet passports = wb.createSheet("EntityPassports");
            Row ph = passports.createRow(0);
            ph.createCell(0).setCellValue("id");
            ph.createCell(1).setCellValue("type");
            ph.createCell(2).setCellValue("sojournMin");
            ph.createCell(3).setCellValue("tons");
            ph.createCell(4).setCellValue("createdTick");
            ph.createCell(5).setCellValue("departTick");
            ph.createCell(6).setCellValue("zone");
            Object entitiesRaw = entity.get("entities");
            if (entitiesRaw instanceof List<?> rows) {
                int pr = 1;
                for (Object rowObj : rows) {
                    if (!(rowObj instanceof Map<?, ?> m)) {
                        continue;
                    }
                    @SuppressWarnings("unchecked")
                    Map<String, Object> passport = (Map<String, Object>) m;
                    Row excelRow = passports.createRow(pr++);
                    excelRow.createCell(0).setCellValue(String.valueOf(passport.getOrDefault("id", "")));
                    excelRow.createCell(1).setCellValue(String.valueOf(passport.getOrDefault("type", "")));
                    excelRow.createCell(2).setCellValue(String.valueOf(passport.getOrDefault("sojournMin", "")));
                    excelRow.createCell(3).setCellValue(String.valueOf(passport.getOrDefault("tons", "")));
                    excelRow.createCell(4).setCellValue(String.valueOf(passport.getOrDefault("createdTick", "")));
                    excelRow.createCell(5).setCellValue(String.valueOf(passport.getOrDefault("departTick", "")));
                    excelRow.createCell(6).setCellValue(String.valueOf(passport.getOrDefault("zone", "")));
                }
            }
            Sheet zones = wb.createSheet("ZoneTrace");
            Row zh = zones.createRow(0);
            zh.createCell(0).setCellValue("t");
            zh.createCell(1).setCellValue("entityId");
            zh.createCell(2).setCellValue("type");
            zh.createCell(3).setCellValue("zone");
            zh.createCell(4).setCellValue("action");
            Object zoneRaw = entity.get("zoneTrace");
            if (zoneRaw instanceof List<?> zrows) {
                int zr = 1;
                for (Object rowObj : zrows) {
                    if (!(rowObj instanceof Map<?, ?> m)) {
                        continue;
                    }
                    Row excelRow = zones.createRow(zr++);
                    excelRow.createCell(0).setCellValue(cellStr(m, "t"));
                    excelRow.createCell(1).setCellValue(cellStr(m, "entityId"));
                    excelRow.createCell(2).setCellValue(cellStr(m, "type"));
                    excelRow.createCell(3).setCellValue(cellStr(m, "zone"));
                    excelRow.createCell(4).setCellValue(cellStr(m, "action"));
                }
            }
            wb.write(out);
            return out.toByteArray();
        } catch (Exception ex) {
            throw new IllegalStateException("Excel export failed", ex);
        }
    }

    public void publishHubProgress(String modelPath, double pct, String message) {
        // Best-effort: system write onto model variables (visible via /ws/objects). Via SimObjectAccess.
        try {
            if (simObjectAccess.findByPath(modelPath).isEmpty()) {
                return;
            }
            DataSchema schema = DataSchema.builder("stringValue").field("value", FieldType.STRING).build();
            simObjectAccess.setSystemVariableValue(
                    modelPath,
                    "runProgressPct",
                    DataRecord.single(schema, Map.of("value", String.valueOf(pct)))
            );
            simObjectAccess.setSystemVariableValue(
                    modelPath,
                    "runProgressMessage",
                    DataRecord.single(schema, Map.of("value", message != null ? message : ""))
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

    private static String cellStr(Map<?, ?> m, String key) {
        Object v = m.get(key);
        return v == null ? "" : String.valueOf(v);
    }

    /** Coerce loosely typed JSON/map params to {@code Map<String, Double>}. */
    public static Map<String, Double> toDoubleMap(Object raw) {
        if (!(raw instanceof Map<?, ?> m) || m.isEmpty()) {
            return Map.of();
        }
        Map<String, Double> out = new LinkedHashMap<>();
        for (var e : m.entrySet()) {
            if (e.getKey() == null || e.getValue() == null) {
                continue;
            }
            String name = String.valueOf(e.getKey());
            if (e.getValue() instanceof Number n) {
                out.put(name, n.doubleValue());
            } else {
                try {
                    out.put(name, Double.parseDouble(String.valueOf(e.getValue())));
                } catch (NumberFormatException ex) {
                    throw new IllegalArgumentException(
                            "Parameter '" + name + "' must be numeric, got: " + e.getValue(), ex);
                }
            }
        }
        return out;
    }
}
