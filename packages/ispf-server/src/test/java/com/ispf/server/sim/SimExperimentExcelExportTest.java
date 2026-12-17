package com.ispf.server.sim;

import com.ispf.server.platform.PlatformJobService;
import com.ispf.server.spi.SimObjectAccess;
import org.apache.poi.ss.SpreadsheetVersion;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SimExperimentExcelExportTest {

    @Mock
    private JdbcTemplate jdbcTemplate;
    @Mock
    private PlatformJobService jobService;
    @Mock
    private SimModelService modelService;
    @Mock
    private SimObjectAccess simObjectAccess;
    @Mock
    private SimTwinBindingService bindingService;

    private SimExperimentService service;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void setUp() {
        service = new SimExperimentService(
                jdbcTemplate,
                objectMapper,
                jobService,
                modelService,
                simObjectAccess,
                bindingService
        );
    }

    @Test
    void longPoseAndAnimationTracesExportAsRows() throws Exception {
        UUID runId = UUID.randomUUID();
        String longNode = "n".repeat(40_000);
        List<Map<String, Object>> poses = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            Map<String, Object> pose = new LinkedHashMap<>();
            pose.put("t", i);
            pose.put("entityId", i);
            pose.put("type", "ship");
            pose.put("x", 1.5);
            pose.put("y", 2.5);
            pose.put("node", i == 0 ? longNode : "berth");
            pose.put("action", "move_end");
            pose.put("segment", "seg-" + i);
            poses.add(pose);
        }
        List<Map<String, Object>> frames = List.of(Map.of(
                "t", 3,
                "entities", List.of(
                        Map.of("id", 7, "x", 4.0, "y", 8.0, "type", "ship"),
                        Map.of("id", 8, "x", 1.0, "y", 2.0, "type", "truck")
                )
        ));
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("createdByType", Map.of("ship", 1));
        stats.put("poseTrace", poses);
        stats.put("animationFrames", frames);
        stats.put("zoneTrace", List.of(Map.of(
                "t", 1, "entityId", 7, "type", "ship", "zone", "berth", "action", "enter")));
        stats.put("entities", List.of(Map.of("id", "7", "type", "ship", "zone", "berth")));
        stats.put("notes", "x".repeat(40_000));

        when(jdbcTemplate.queryForList(anyString(), eq(runId))).thenReturn(List.of(Map.of(
                "kpi_json", "{\"departures\":1}",
                "entity_stats_json", objectMapper.writeValueAsString(stats)
        )));

        byte[] xlsx = service.exportRunExcel(runId);

        int max = SpreadsheetVersion.EXCEL2007.getMaxTextLength();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            Sheet posesSheet = wb.getSheet("PoseTrace");
            assertThat(posesSheet).isNotNull();
            assertThat(posesSheet.getLastRowNum()).isEqualTo(50);
            assertThat(posesSheet.getRow(1).getCell(5).getStringCellValue())
                    .endsWith("…[truncated]")
                    .hasSize(max);
            Sheet framesSheet = wb.getSheet("AnimationFrames");
            assertThat(framesSheet.getLastRowNum()).isEqualTo(2);
            assertThat(framesSheet.getRow(1).getCell(1).getStringCellValue()).isEqualTo("7");
            assertThat(framesSheet.getRow(2).getCell(2).getStringCellValue()).isEqualTo("truck");
            Sheet statsSheet = wb.getSheet("EntityStats");
            assertThat(cellValue(statsSheet, "poseTrace")).isEqualTo("50 rows on sheet PoseTrace");
            assertThat(cellValue(statsSheet, "animationFrames")).isEqualTo("2 rows on sheet AnimationFrames");
            assertThat(cellValue(statsSheet, "notes")).endsWith("…[truncated]").hasSize(max);
            assertThat(wb.getSheet("ZoneTrace").getLastRowNum()).isEqualTo(1);
            assertThat(wb.getSheet("EntityPassports").getLastRowNum()).isEqualTo(1);
            for (Sheet sheet : wb) {
                for (Row excelRow : sheet) {
                    for (Cell cell : excelRow) {
                        if (cell.getCellType() == CellType.STRING) {
                            assertThat(cell.getStringCellValue().length()).isLessThanOrEqualTo(max);
                        }
                    }
                }
            }
        }
    }

    @Test
    void rowLimitMarksTruncationAndSkippedValuesDoNot() throws Exception {
        List<Object> poses = new ArrayList<>();
        poses.add("not-a-map");
        poses.add(Map.of("t", 1, "entityId", 1));
        poses.add(Map.of("t", 2, "entityId", 2));
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            SimExperimentService.TraceSheet sheet = SimExperimentService.writePoseTrace(wb, poses, 100);
            assertThat(sheet.rows()).isEqualTo(2);
            assertThat(sheet.truncatedByRowLimit()).isFalse();
            assertThat(SimExperimentService.traceNote("PoseTrace", sheet)).isEqualTo("2 rows on sheet PoseTrace");
        }
        poses.add(Map.of("t", 3, "entityId", 3));
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            // Header is row 0, so maxRows 3 leaves two data rows.
            SimExperimentService.TraceSheet sheet = SimExperimentService.writePoseTrace(wb, poses, 3);
            assertThat(sheet.rows()).isEqualTo(2);
            assertThat(sheet.truncatedByRowLimit()).isTrue();
            assertThat(SimExperimentService.traceNote("PoseTrace", sheet))
                    .isEqualTo("2 rows on sheet PoseTrace (truncated)");
        }
        List<Map<String, Object>> frames = List.of(Map.of(
                "t", 1,
                "entities", List.of(Map.of("id", 1), Map.of("id", 2), Map.of("id", 3))
        ));
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            SimExperimentService.TraceSheet sheet = SimExperimentService.writeAnimationFrames(wb, frames, 3);
            assertThat(sheet.rows()).isEqualTo(2);
            assertThat(sheet.truncatedByRowLimit()).isTrue();
            assertThat(SimExperimentService.traceNote("AnimationFrames", sheet))
                    .isEqualTo("2 rows on sheet AnimationFrames (truncated)");
        }
    }

    private static String cellValue(Sheet sheet, String key) {
        for (Row row : sheet) {
            Cell name = row.getCell(0);
            if (name != null && key.equals(name.getStringCellValue())) {
                return row.getCell(1).getStringCellValue();
            }
        }
        throw new AssertionError("missing " + key);
    }
}
