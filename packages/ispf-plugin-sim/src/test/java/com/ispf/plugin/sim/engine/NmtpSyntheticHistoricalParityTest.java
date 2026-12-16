package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Э1 historical-mode acceptance on SYNTHETIC data against the <strong>real NMTP</strong>
 * DES model ({@code examples/nmtp-sim/sim-model-historical.json}), not a 3-block twin.
 * <p>
 * Aggregate side is {@link NmtpAggregateBaseline} (reconstructed NMTP process with shunt /
 * laycan / weather factors) — not customer {@code nm_simulate}, not a clone of a toy DES.
 * Guide: |rel| ≤ 10%; DES no worse. Threshold is not loosened if NMTP DES misses.
 * Does not replace a later customer-period check.
 */
class NmtpSyntheticHistoricalParityTest {

    private static final double REL_TOL = 0.10;

    @Test
    void nmtpHistoricalSyntheticWithinTenPercentOfNmtpAggregate() throws Exception {
        final long seed = 1L;
        // Same master seed so weather Markov stream "weather" is comparable (not identical path).
        NmtpAggregateBaseline.Kpis agg = NmtpAggregateBaseline.run(seed);
        assertThat(agg.shipsCompleted()).as("aggregate must complete ships").isGreaterThan(0);

        Map<String, Object> nmtp = loadNmtpHistoricalWithSyntheticPeriod();
        assertThat(nmtp.get("id")).as("must keep NMTP model id").isEqualTo("nmtp-metals-export-historical");
        assertFlowKeepsNmtpBlocks(nmtp);
        double stackInit = stackInitTons(nmtp);

        SimResults des = new SimModelCompiler()
                .compile(nmtp)
                .run(seed, Map.of(), Map.of(), new AtomicBoolean(false));

        double desDaily = desDailyLoading(des, stackInit);
        double desDwell = desShipDwell(des);

        double loadRel = relDev(desDaily, agg.dailyLoadingTonsPerDay());
        double dwellRel = relDev(desDwell, agg.shipDwellMeanMin());

        boolean desNoWorseLoading = desDaily >= agg.dailyLoadingTonsPerDay() * (1.0 - REL_TOL);
        boolean desNoWorseDwell = !Double.isNaN(desDwell)
                && desDwell <= agg.shipDwellMeanMin() * (1.0 + REL_TOL);

        System.out.printf(
                "SYNTHETIC NMTP hist parity (real sim-model-historical.json + synthetic tables;%n"
                        + "  not customer data; aggregate=NmtpAggregateBaseline reconstructed, not nm_simulate):%n"
                        + "  dailyLoading t/d  DES=%.2f  AGG=%.2f  |rel|=%.4f  desNoWorse=%s%n"
                        + "  shipDwell min    DES=%.2f  AGG=%.2f  |rel|=%.4f  desNoWorse=%s%n"
                        + "  events=%d  shipsCompleted AGG=%d%n",
                desDaily, agg.dailyLoadingTonsPerDay(), loadRel, desNoWorseLoading,
                desDwell, agg.shipDwellMeanMin(), dwellRel, desNoWorseDwell,
                des.eventsProcessed(), agg.shipsCompleted()
        );

        assertThat(loadRel)
                .as("NMTP daily loading |DES-AGG|/AGG=%.4f must be ≤ %.2f (SYNTHETIC; do not loosen)",
                        loadRel, REL_TOL)
                .isLessThanOrEqualTo(REL_TOL);
        assertThat(dwellRel)
                .as("NMTP ship dwell |DES-AGG|/AGG=%.4f must be ≤ %.2f (SYNTHETIC; do not loosen)",
                        dwellRel, REL_TOL)
                .isLessThanOrEqualTo(REL_TOL);
        assertThat(desNoWorseLoading).as("DES daily loading no worse than aggregate").isTrue();
        assertThat(desNoWorseDwell).as("DES ship dwell no worse than aggregate").isTrue();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> loadNmtpHistoricalWithSyntheticPeriod() throws Exception {
        Path path = resolve("examples/nmtp-sim/sim-model-historical.json");
        assertThat(path).exists();
        Map<String, Object> doc = new ObjectMapper().readValue(Files.readString(path), Map.class);
        Map<String, Object> time = (Map<String, Object>) doc.get("time");
        time.put("horizon", NmtpSyntheticPeriod.HORIZON_MIN + "m");
        time.put("warmup", "0");

        // Keep full NMTP flow; only replace Source arrival modes/tables for the 7d synthetic period.
        List<Map<String, Object>> flow = (List<Map<String, Object>>) doc.get("flow");
        for (Map<String, Object> block : flow) {
            String id = String.valueOf(block.get("id"));
            if ("wagonSrc".equals(id)) {
                block.put("mode", "historical");
                block.put("arrivals", NmtpSyntheticPeriod.wagonArrivals());
                block.remove("interarrival");
            } else if ("truckSrc".equals(id)) {
                block.put("mode", "historical");
                block.put("arrivals", NmtpSyntheticPeriod.truckArrivals());
                block.remove("interarrival");
            } else if ("shipSrc".equals(id)) {
                block.put("mode", "historical");
                block.put("arrivals", NmtpSyntheticPeriod.shipArrivals());
                block.remove("interarrival");
            }
        }
        Map<String, Object> outputs = (Map<String, Object>) doc.computeIfAbsent("outputs", k -> new java.util.LinkedHashMap<>());
        outputs.put("zoneTrace", false);
        return doc;
    }

    @SuppressWarnings("unchecked")
    private static void assertFlowKeepsNmtpBlocks(Map<String, Object> doc) {
        List<Map<String, Object>> flow = (List<Map<String, Object>>) doc.get("flow");
        List<String> ids = flow.stream().map(b -> String.valueOf(b.get("id"))).toList();
        assertThat(ids).contains(
                "wagonSrc", "shuntHold", "railMove", "crewShiftGate", "wagonKindSelect",
                "gondolaUnload", "hopperUnload", "toStack",
                "truckSrc", "kpp", "shipSrc", "laycan", "berthSvc", "megaHaul"
        );
        assertThat(doc.get("calendars")).isInstanceOf(Map.class);
        assertThat(doc.get("weather")).isInstanceOf(Map.class);
        assertThat(doc.get("networks")).isInstanceOf(Map.class);
    }

    private static double relDev(double des, double agg) {
        return Math.abs(des - agg) / Math.max(1e-9, Math.abs(agg));
    }

    /** Daily loading = net tons added to stackW1 over the period / 7. */
    private static double desDailyLoading(SimResults r, double stackInit) {
        double stack = storeTons(r, "stackW1");
        return Math.max(0.0, stack - stackInit) / NmtpSyntheticPeriod.DAYS;
    }

    @SuppressWarnings("unchecked")
    private static double stackInitTons(Map<String, Object> doc) {
        Object init = doc.get("init");
        if (!(init instanceof Map<?, ?> initMap)) {
            return 0.0;
        }
        Object map = initMap.get("map");
        if (!(map instanceof List<?> list)) {
            return 0.0;
        }
        for (Object row : list) {
            if (!(row instanceof Map<?, ?> m)) {
                continue;
            }
            if ("stackW1.tons".equals(String.valueOf(m.get("target"))) && m.get("value") instanceof Number n) {
                return n.doubleValue();
            }
        }
        return 0.0;
    }

    private static double desShipDwell(SimResults r) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> passports = (List<Map<String, Object>>) r.entityStats().get("entities");
        List<Double> dwells = new ArrayList<>();
        for (Map<String, Object> row : passports) {
            if (!"Ship".equals(row.get("type"))) {
                continue;
            }
            // sink or horizon_flush — prefer completed sinks
            if (!"sink".equals(row.get("disposition"))) {
                continue;
            }
            Object s = row.get("sojournMin");
            if (s instanceof Number n) {
                dwells.add(n.doubleValue());
            }
        }
        assertThat(dwells).as("NMTP DES must complete some ships at Sink").isNotEmpty();
        return dwells.stream().mapToDouble(d -> d).average().orElse(Double.NaN);
    }

    private static double storeTons(SimResults r, String storeId) {
        Object v = r.entityStats().get("store." + storeId + ".tons");
        return v instanceof Number n ? n.doubleValue() : 0.0;
    }

    private static Path resolve(String relative) {
        Path path = Path.of("../../" + relative).toAbsolutePath().normalize();
        if (!Files.exists(path)) {
            path = Path.of(relative).toAbsolutePath().normalize();
        }
        return path;
    }
}
