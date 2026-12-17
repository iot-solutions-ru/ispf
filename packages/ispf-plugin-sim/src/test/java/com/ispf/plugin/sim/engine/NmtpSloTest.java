package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Э1 acceptance timing gates for NMTP example (wall-clock on CI host).
 * Target: 15d ≤ 30s; short scenario preview (SSP, 1d) ≤ 5s.
 */
class NmtpSloTest {

    @Test
    void shortScenarioPreviewOneDayUnderFiveSeconds() throws Exception {
        Map<String, Object> doc = loadNmtp();
        CompiledSimModel compiled = new SimModelCompiler().compile(doc);
        long t0 = System.nanoTime();
        SimResults r = compiled.run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        double s = (System.nanoTime() - t0) / 1e9;
        System.out.printf("NMTP SSP 1d: %.3fs events=%d%n", s, r.eventsProcessed());
        assertThat(r.eventsProcessed()).isGreaterThan(10);
        // Measured ~0.06–0.3s on 4-vCPU cloud runners — tighten to document target ≤5s.
        assertThat(s).as("SSP 1d ≤ 5s (document target)").isLessThanOrEqualTo(5.0);
    }

    @Test
    void fifteenDayHorizonUnderThirtySeconds() throws Exception {
        Map<String, Object> doc = loadNmtp();
        @SuppressWarnings("unchecked")
        Map<String, Object> time = (Map<String, Object>) doc.get("time");
        time.put("horizon", "15d");
        CompiledSimModel compiled = new SimModelCompiler().compile(doc);
        long t0 = System.nanoTime();
        SimResults r = compiled.run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        double s = (System.nanoTime() - t0) / 1e9;
        System.out.printf("NMTP 15d: %.3fs events=%d departures=%.0f (target≤30s)%n",
                s, r.eventsProcessed(), r.kpi().getOrDefault("departures", 0.0));
        assertThat(r.eventsProcessed()).isGreaterThan(100);
        // Measured ~1–3s on 4-vCPU cloud runners — tighten to document target ≤30s.
        assertThat(s).as("NMTP 15d ≤ 30s (document target)").isLessThanOrEqualTo(30.0);
        assertThat(r.entityStats().get("zoneTrace")).isInstanceOf(java.util.List.class);
        assertThat(r.entityStats().get("entities")).isInstanceOf(java.util.List.class);
    }

    @Test
    void historicalVariantRunsAndProducesFewerOrEqualArrivalsThanStochasticPeer() throws Exception {
        Path hist = resolve("examples/nmtp-sim/sim-model-historical.json");
        assertThat(hist).exists();
        @SuppressWarnings("unchecked")
        Map<String, Object> histDoc = new ObjectMapper().readValue(Files.readString(hist), Map.class);
        Map<String, Object> stoDoc = loadNmtp();
        // Same short horizon for fair compare.
        @SuppressWarnings("unchecked")
        Map<String, Object> ht = (Map<String, Object>) histDoc.get("time");
        @SuppressWarnings("unchecked")
        Map<String, Object> st = (Map<String, Object>) stoDoc.get("time");
        ht.put("horizon", "1d");
        st.put("horizon", "1d");
        SimResults histR = new SimModelCompiler().compile(histDoc).run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        SimResults stoR = new SimModelCompiler().compile(stoDoc).run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        double histArr = histR.kpi().getOrDefault("arrivals.Wagon", histR.kpi().getOrDefault("arrivals", 0.0));
        double stoArr = stoR.kpi().getOrDefault("arrivals.Wagon", stoR.kpi().getOrDefault("arrivals", 0.0));
        System.out.printf("historical Wagon arrivals=%.0f stochastic=%.0f (customer data verify remains with customer)%n",
                histArr, stoArr);
        assertThat(histR.eventsProcessed()).isGreaterThan(0);
        // Historical table is a fixed sample (24 wagons) — must not explode past stochastic peer.
        assertThat(histArr).isLessThanOrEqualTo(stoArr + 1.0);
    }

    /**
     * Smoke only: small example historical table still runs. Acceptance parity is
     * {@link NmtpSyntheticHistoricalParityTest} (SYNTHETIC 7d vs reconstructed aggregate).
     */
    @Test
    void historicalExampleTableStillRunsSmoke() throws Exception {
        Path hist = resolve("examples/nmtp-sim/sim-model-historical.json");
        assertThat(hist).exists();
        @SuppressWarnings("unchecked")
        Map<String, Object> histDoc = new ObjectMapper().readValue(Files.readString(hist), Map.class);
        SimResults histR = new SimModelCompiler().compile(histDoc).run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(histR.eventsProcessed())
                .as("small example historical table must still run (acceptance is NmtpSyntheticHistoricalParityTest)")
                .isGreaterThan(0);
        System.out.println(
                "historical example smoke OK — acceptance parity is SYNTHETIC 7d vs reconstructed aggregate "
                        + "(see NmtpSyntheticHistoricalParityTest; not customer nm_simulate)"
        );
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> loadNmtp() throws Exception {
        Path path = resolve("examples/nmtp-sim/sim-model.json");
        assertThat(path).exists();
        return new ObjectMapper().readValue(Files.readString(path), Map.class);
    }

    private static Path resolve(String relative) {
        Path path = Path.of("../../" + relative).toAbsolutePath().normalize();
        if (!Files.exists(path)) {
            path = Path.of(relative).toAbsolutePath().normalize();
        }
        return path;
    }
}
