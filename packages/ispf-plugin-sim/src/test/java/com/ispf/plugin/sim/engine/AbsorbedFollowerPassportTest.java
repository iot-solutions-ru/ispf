package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Э1 acceptance: every wagon/truck absorbed by Transporter trailerCapacity must still
 * get an Excel/DB passport row (disposeWithPassport path), and incomplete combine
 * leftovers at horizon must be flushed.
 */
class AbsorbedFollowerPassportTest {

    @Test
    void transporterBatchWritesPassportForEveryAbsorbedFollower() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "passport-trailer");
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", "200m", "tickResolutionMs", 1_000));
        doc.put("networks", Map.of("road", Map.of(
                "nodes", List.of(Map.of("id", "A", "x", 0, "y", 0), Map.of("id", "B", "x", 30, "y", 0)),
                "segments", List.of(
                        Map.of("id", "ab", "from", "A", "to", "B", "lengthM", 30, "speedMps", 15, "capacity", 4)
                )
        )));
        doc.put("agents", Map.of("Wagon", Map.of("defaults", Map.of("tons", 10))));
        doc.put("distributions", List.of(Map.of("id", "arr", "type", "constant", "value", 1.0)));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of("id", "src", "block", "Source", "agent", "Wagon", "interarrival", "dist.arr", "next", "haul"));
        flow.add(Map.of(
                "id", "haul",
                "block", "Transporter",
                "network", "road",
                "from", "A",
                "to", "B",
                "trailerCapacity", 3,
                "next", "sink"
        ));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        SimResults r = new SimModelCompiler().compile(doc).run(3L, Map.of(), Map.of(), new AtomicBoolean(false));
        @SuppressWarnings("unchecked")
        Map<String, Number> created = (Map<String, Number>) r.entityStats().get("createdByType");
        int wagonsCreated = created.getOrDefault("Wagon", 0).intValue();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> passports = (List<Map<String, Object>>) r.entityStats().get("entities");
        long wagonPassports = passports.stream().filter(row -> "Wagon".equals(row.get("type"))).count();
        long absorbed = passports.stream()
                .filter(row -> "transporter_batched".equals(row.get("disposition")))
                .count();
        assertThat(wagonsCreated).isGreaterThan(0);
        assertThat(wagonPassports)
                .as("every created Wagon must have a passport (sink or absorbed)")
                .isEqualTo(wagonsCreated);
        assertThat(absorbed)
                .as("trailerCapacity=3 must absorb followers with passports")
                .isGreaterThan(0);
    }

    @Test
    void incompleteCombineQueueFlushedAtHorizon() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "passport-flush");
        doc.put("version", "1.0.0");
        // One historical arrival at t=0 into Combine(need=2) → stuck until horizon flush.
        doc.put("time", Map.of("unit", "min", "horizon", "10m", "tickResolutionMs", 60_000));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of(
                "id", "src",
                "block", "Source",
                "agent", "Part",
                "mode", "table",
                "arrivals", List.of(Map.of("t", 0)),
                "next", "join"
        ));
        flow.add(Map.of("id", "join", "block", "Combine", "batchSize", 2, "next", "sink"));
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        SimResults r = new SimModelCompiler().compile(doc).run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> passports = (List<Map<String, Object>>) r.entityStats().get("entities");
        assertThat(passports).isNotEmpty();
        assertThat(passports.stream().anyMatch(row -> "horizon_flush".equals(row.get("disposition"))))
                .as("leftover Combine waiter must be passport-flushed at horizon")
                .isTrue();
        @SuppressWarnings("unchecked")
        Map<String, Number> live = (Map<String, Number>) r.entityStats().get("liveByType");
        int liveParts = live == null ? 0 : live.getOrDefault("Part", 0).intValue();
        // Summary is snapshotted before passport flush so liveByType reflects horizon leftovers.
        assertThat(liveParts).as("liveByType keeps the incomplete Combine waiter at horizon").isEqualTo(1);
        assertThat(passports.stream()
                .filter(row -> "horizon_flush".equals(row.get("disposition")))
                .map(row -> ((Number) row.get("departTick")).longValue())
                .findFirst())
                .hasValue(10L);
    }

    @Test
    void nmtpWagonPassportsCoverCreatedWagons() throws Exception {
        Path path = resolve("examples/nmtp-sim/sim-model.json");
        assertThat(path).exists();
        @SuppressWarnings("unchecked")
        Map<String, Object> doc = new ObjectMapper().readValue(Files.readString(path), Map.class);
        @SuppressWarnings("unchecked")
        Map<String, Object> time = (Map<String, Object>) doc.get("time");
        time.put("horizon", "1d");
        SimResults r = new SimModelCompiler().compile(doc).run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        @SuppressWarnings("unchecked")
        Map<String, Number> created = (Map<String, Number>) r.entityStats().get("createdByType");
        int wagons = created.getOrDefault("Wagon", 0).intValue();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> passports = (List<Map<String, Object>>) r.entityStats().get("entities");
        long wagonPassports = passports.stream().filter(row -> "Wagon".equals(row.get("type"))).count();
        System.out.printf("NMTP 1d Wagon created=%d passports=%d%n", wagons, wagonPassports);
        assertThat(wagons).isGreaterThan(0);
        assertThat(wagonPassports)
                .as("NMTP Wagon passports must cover every created wagon (incl. trailerCapacity absorbs)")
                .isEqualTo(wagons);
    }

    private static Path resolve(String relative) {
        Path path = Path.of("../../" + relative).toAbsolutePath().normalize();
        if (!Files.exists(path)) {
            path = Path.of(relative).toAbsolutePath().normalize();
        }
        return path;
    }
}
