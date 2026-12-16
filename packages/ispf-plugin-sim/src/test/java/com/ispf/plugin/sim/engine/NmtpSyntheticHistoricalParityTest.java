package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Э1 historical-mode acceptance on SYNTHETIC data (not customer data).
 * <p>
 * Compares DES historical mode to the reconstructed aggregate baseline
 * ({@link NmtpAggregateBaseline}), not to stochastic DES and not to the
 * missing customer {@code nm_simulate}. Guide: |rel| ≤ 10% on daily loading
 * and ship dwell; DES must be no worse than aggregate on those KPIs.
 * <p>
 * Does not replace a later check on customer reference periods.
 */
class NmtpSyntheticHistoricalParityTest {

    private static final double REL_TOL = 0.10;

    @Test
    void syntheticHistoricalDesWithinTenPercentOfReconstructedAggregate() {
        NmtpAggregateBaseline.Kpis agg = NmtpAggregateBaseline.run();
        assertThat(agg.shipsCompleted()).as("aggregate must complete ships").isGreaterThan(0);
        assertThat(agg.dailyLoadingTonsPerDay()).isGreaterThan(0);

        SimResults des = new SimModelCompiler()
                .compile(syntheticHistoricalDoc())
                .run(1L, Map.of(), Map.of(), new AtomicBoolean(false));

        double desDaily = desDailyLoading(des);
        double desDwell = desShipDwell(des);

        double loadRel = relDev(desDaily, agg.dailyLoadingTonsPerDay());
        double dwellRel = relDev(desDwell, agg.shipDwellMeanMin());

        boolean desNoWorseLoading = desDaily >= agg.dailyLoadingTonsPerDay() * (1.0 - REL_TOL);
        boolean desNoWorseDwell = desDwell <= agg.shipDwellMeanMin() * (1.0 + REL_TOL);

        System.out.printf(
                "SYNTHETIC hist parity (not customer data; not nm_simulate):%n"
                        + "  dailyLoading t/d  DES=%.2f  AGG=%.2f  |rel|=%.4f  desNoWorse=%s%n"
                        + "  shipDwell min    DES=%.2f  AGG=%.2f  |rel|=%.4f  desNoWorse=%s%n"
                        + "  inboundTons AGG=%.0f  shipsCompleted DES≈passports AGG=%d%n",
                desDaily, agg.dailyLoadingTonsPerDay(), loadRel, desNoWorseLoading,
                desDwell, agg.shipDwellMeanMin(), dwellRel, desNoWorseDwell,
                agg.inboundTons(), agg.shipsCompleted()
        );

        assertThat(loadRel)
                .as("daily loading |DES-AGG|/AGG=%.4f must be ≤ %.2f (SYNTHETIC; reconstructed aggregate)",
                        loadRel, REL_TOL)
                .isLessThanOrEqualTo(REL_TOL);
        assertThat(dwellRel)
                .as("ship dwell |DES-AGG|/AGG=%.4f must be ≤ %.2f (SYNTHETIC; reconstructed aggregate)",
                        dwellRel, REL_TOL)
                .isLessThanOrEqualTo(REL_TOL);
        assertThat(desNoWorseLoading)
                .as("DES daily loading must be no worse than aggregate (within 10%)")
                .isTrue();
        assertThat(desNoWorseDwell)
                .as("DES ship dwell must be no worse than aggregate (within 10%)")
                .isTrue();
    }

    private static double relDev(double des, double agg) {
        return Math.abs(des - agg) / Math.max(1e-9, Math.abs(agg));
    }

    private static double desDailyLoading(SimResults r) {
        // Tons credited to stack from wagon+truck stores (initial empty in synthetic model).
        double stack = storeTons(r, "stackW1");
        return stack / NmtpSyntheticPeriod.DAYS;
    }

    private static double desShipDwell(SimResults r) {
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> passports = (List<Map<String, Object>>) r.entityStats().get("entities");
        List<Double> dwells = new ArrayList<>();
        for (Map<String, Object> row : passports) {
            if (!"Ship".equals(row.get("type"))) {
                continue;
            }
            if (!"sink".equals(row.get("disposition"))) {
                continue;
            }
            Object s = row.get("sojournMin");
            if (s instanceof Number n) {
                dwells.add(n.doubleValue());
            }
        }
        assertThat(dwells).as("DES must complete some ships with sink passports").isNotEmpty();
        return dwells.stream().mapToDouble(d -> d).average().orElse(Double.NaN);
    }

    private static double storeTons(SimResults r, String storeId) {
        Object v = r.entityStats().get("store." + storeId + ".tons");
        return v instanceof Number n ? n.doubleValue() : 0.0;
    }

    /**
     * Minimal historical DES twin of the synthetic period: fixed arrivals,
     * constant delays, always-open calendars — SYNTHETIC, not customer data.
     */
    static Map<String, Object> syntheticHistoricalDoc() {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", "nmtp-synthetic-historical-7d");
        doc.put("version", "1.0.0-e1-synthetic");
        doc.put("time", Map.of(
                "unit", "min",
                "horizon", NmtpSyntheticPeriod.HORIZON_MIN + "m",
                "warmup", "0",
                "tickResolutionMs", 60_000
        ));
        doc.put("distributions", Map.of(
                "wagonUnload", Map.of("type", "constant", "value", (double) NmtpSyntheticPeriod.WAGON_UNLOAD_MIN),
                "truckHandle", Map.of("type", "constant", "value", (double) NmtpSyntheticPeriod.TRUCK_HANDLE_MIN),
                "shipBerth", Map.of("type", "constant", "value", (double) NmtpSyntheticPeriod.SHIP_BERTH_MIN)
        ));
        // Separate pools so DES matches the reconstructed aggregate (no cross-stream HOL).
        doc.put("resources", List.of(
                Map.of("id", "wagonSlots", "capacity", 4),
                Map.of("id", "truckSlots", "capacity", 2),
                Map.of("id", "berths", "capacity", NmtpSyntheticPeriod.BERTHS)
        ));
        doc.put("agents", Map.of(
                "Wagon", Map.of("defaults", Map.of("tons", 65)),
                "Truck", Map.of("defaults", Map.of("tons", 25)),
                "Ship", Map.of("defaults", Map.of("tons", 1, "cargoTons", 2000))
        ));
        List<Map<String, Object>> flow = new ArrayList<>();
        flow.add(Map.of(
                "id", "wagonSrc",
                "block", "Source",
                "agent", "Wagon",
                "mode", "historical",
                "arrivals", NmtpSyntheticPeriod.wagonArrivals(),
                "next", "wagonUnload"
        ));
        flow.add(Map.of(
                "id", "wagonUnload",
                "block", "Service",
                "seize", List.of("wagonSlots"),
                "delay", "dist.wagonUnload",
                "next", "wagonStore"
        ));
        flow.add(Map.of(
                "id", "wagonStore",
                "block", "Store",
                "storage", "stackW1",
                "capacityTons", 500_000,
                "next", "wagonSink"
        ));
        flow.add(Map.of("id", "wagonSink", "block", "Sink"));

        flow.add(Map.of(
                "id", "truckSrc",
                "block", "Source",
                "agent", "Truck",
                "mode", "historical",
                "arrivals", NmtpSyntheticPeriod.truckArrivals(),
                "next", "truckHandle"
        ));
        flow.add(Map.of(
                "id", "truckHandle",
                "block", "Service",
                "seize", List.of("truckSlots"),
                "delay", "dist.truckHandle",
                "next", "truckStore"
        ));
        flow.add(Map.of(
                "id", "truckStore",
                "block", "Store",
                "storage", "stackW1",
                "capacityTons", 500_000,
                "next", "truckSink"
        ));
        flow.add(Map.of("id", "truckSink", "block", "Sink"));

        flow.add(Map.of(
                "id", "shipSrc",
                "block", "Source",
                "agent", "Ship",
                "mode", "historical",
                "arrivals", NmtpSyntheticPeriod.shipArrivals(),
                "next", "shipBerth"
        ));
        flow.add(Map.of(
                "id", "shipBerth",
                "block", "Service",
                "seize", List.of("berths"),
                "delay", "dist.shipBerth",
                "next", "shipSink"
        ));
        flow.add(Map.of("id", "shipSink", "block", "Sink"));
        doc.put("flow", flow);
        doc.put("outputs", Map.of(
                "zoneTrace", false,
                "kpi", List.of("departures", "sojourn.mean", "arrivals.Ship", "arrivals.Wagon", "arrivals.Truck")
        ));
        return doc;
    }
}
