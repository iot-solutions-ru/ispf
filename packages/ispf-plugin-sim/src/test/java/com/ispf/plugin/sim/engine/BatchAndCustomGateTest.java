package com.ispf.plugin.sim.engine;

import com.ispf.plugin.sim.model.SimModelCompiler;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

class BatchAndCustomGateTest {

    @Test
    void batchAccumulatesEntitiesAndEmitsOneLead() {
        Map<String, Object> doc = baseDoc("batch-acc", "200m");
        List<Map<String, Object>> flow = new ArrayList<>();
        Map<String, Object> src = new LinkedHashMap<>();
        src.put("id", "src");
        src.put("block", "Source");
        src.put("agent", "Job");
        src.put("mode", "historical");
        // 5 arrivals → batchSize 3 ⇒ one lead departs; 2 remain queued in Batch.
        src.put("arrivals", List.of(
                Map.of("t", 1, "tons", 10),
                Map.of("t", 2, "tons", 10),
                Map.of("t", 3, "tons", 10),
                Map.of("t", 4, "tons", 10),
                Map.of("t", 5, "tons", 10)
        ));
        src.put("next", "batch");
        flow.add(src);
        Map<String, Object> batch = new LinkedHashMap<>();
        batch.put("id", "batch");
        batch.put("block", "Batch");
        batch.put("batchSize", 3);
        batch.put("next", "sink");
        flow.add(batch);
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        SimResults r = new SimModelCompiler().compile(doc).run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(r.kpi().getOrDefault("arrivals", 0.0)).isEqualTo(5.0);
        assertThat(r.kpi().getOrDefault("departures", 0.0)).isEqualTo(1.0);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> passports = (List<Map<String, Object>>) r.entityStats().get("entities");
        // Every entity gets a passport: 2 batched followers + 1 sink lead + 2 horizon leftovers.
        assertThat(passports).hasSize(5);
        assertThat(passports.stream().filter(p -> "sink".equals(p.get("disposition"))).count()).isEqualTo(1);
        assertThat(passports.stream().filter(p -> "batched".equals(p.get("disposition"))).count()).isEqualTo(2);
        assertThat(passports.stream().filter(p -> "horizon_flush".equals(p.get("disposition"))).count()).isEqualTo(2);
        Map<String, Object> lead = passports.stream()
                .filter(p -> "sink".equals(p.get("disposition")))
                .findFirst()
                .orElseThrow();
        assertThat(((Number) lead.get("tons")).doubleValue()).isEqualTo(30.0);
    }

    @Test
    void customFalseHoldsClosedGateUntilHorizon() {
        Map<String, Object> doc = baseDoc("custom-closed", "20m");
        List<Map<String, Object>> flow = new ArrayList<>();
        Map<String, Object> src = new LinkedHashMap<>();
        src.put("id", "src");
        src.put("block", "Source");
        src.put("agent", "Job");
        src.put("mode", "historical");
        src.put("arrivals", List.of(Map.of("t", 0, "tons", 10)));
        src.put("next", "gate");
        flow.add(src);
        Map<String, Object> gate = new LinkedHashMap<>();
        gate.put("id", "gate");
        gate.put("block", "Custom");
        gate.put("onEnter", "false");
        gate.put("next", "sink");
        flow.add(gate);
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        SimResults closed = new SimModelCompiler().compile(doc).run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(closed.kpi().getOrDefault("departures", 0.0)).isEqualTo(0.0);
    }

    @Test
    void customAttrGateHoldsThenOpensOnTick() {
        Map<String, Object> doc = baseDoc("custom-open-later", "30m");
        List<Map<String, Object>> flow = new ArrayList<>();
        Map<String, Object> src = new LinkedHashMap<>();
        src.put("id", "src");
        src.put("block", "Source");
        src.put("agent", "Job");
        src.put("mode", "historical");
        src.put("arrivals", List.of(Map.of("t", 0, "tons", 10)));
        src.put("next", "gate");
        flow.add(src);
        Map<String, Object> gate = new LinkedHashMap<>();
        gate.put("id", "gate");
        gate.put("block", "Custom");
        // Bare attr + now: hold until tick ≥ 10, then pass (HOLD_CHECK recheck).
        gate.put("onEnter", "now >= 10");
        gate.put("next", "sink");
        flow.add(gate);
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        SimResults r = new SimModelCompiler().compile(doc).run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(r.kpi().getOrDefault("departures", 0.0)).isEqualTo(1.0);
    }

    @Test
    void customTonsCompareUsesBareAttrRewrite() {
        Map<String, Object> doc = baseDoc("custom-tons", "20m");
        List<Map<String, Object>> flow = new ArrayList<>();
        Map<String, Object> src = new LinkedHashMap<>();
        src.put("id", "src");
        src.put("block", "Source");
        src.put("agent", "Job");
        src.put("mode", "historical");
        src.put("arrivals", List.of(Map.of("t", 0, "tons", 10)));
        src.put("next", "gate");
        flow.add(src);
        Map<String, Object> gate = new LinkedHashMap<>();
        gate.put("id", "gate");
        gate.put("block", "Custom");
        gate.put("onEnter", "tons > 50");
        gate.put("next", "sink");
        flow.add(gate);
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        SimResults closed = new SimModelCompiler().compile(doc).run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(closed.kpi().getOrDefault("departures", 0.0)).isEqualTo(0.0);
    }

    @Test
    void customTruePassesImmediately() {
        Map<String, Object> doc = baseDoc("custom-open", "20m");
        List<Map<String, Object>> flow = new ArrayList<>();
        Map<String, Object> src = new LinkedHashMap<>();
        src.put("id", "src");
        src.put("block", "Source");
        src.put("agent", "Job");
        src.put("mode", "historical");
        src.put("arrivals", List.of(Map.of("t", 0, "tons", 70)));
        src.put("next", "gate");
        flow.add(src);
        Map<String, Object> gate = new LinkedHashMap<>();
        gate.put("id", "gate");
        gate.put("block", "Custom");
        gate.put("onEnter", "tons > 50");
        gate.put("next", "sink");
        flow.add(gate);
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        SimResults open = new SimModelCompiler().compile(doc).run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        assertThat(open.kpi().getOrDefault("departures", 0.0)).isEqualTo(1.0);
    }

    @Test
    void qualifyBareIdentsSkipsKeywordsDotsFunctionsAndSciNotation() {
        assertThat(Replication.qualifyBareIdents("tons > 50", "context")).isEqualTo("context.tons > 50");
        assertThat(Replication.qualifyBareIdents("false", "context")).isEqualTo("false");
        assertThat(Replication.qualifyBareIdents("context.tons > 50", "context")).isEqualTo("context.tons > 50");
        assertThat(Replication.qualifyBareIdents("now >= 10", "context")).isEqualTo("context.now >= 10");
        assertThat(Replication.qualifyBareIdents("size(list) > 0", "context")).isEqualTo("size(context.list) > 0");
        assertThat(Replication.qualifyBareIdents("has(m, 'k')", "context")).isEqualTo("has(context.m, 'k')");
        assertThat(Replication.qualifyBareIdents("x > 1e3", "context")).isEqualTo("context.x > 1e3");
        assertThat(Replication.qualifyBareIdents("y >= 1.5E2", "context")).isEqualTo("context.y >= 1.5E2");
        assertThat(Replication.qualifyBareIdents("items.exists(x, x > 0)", "context"))
                .isEqualTo("context.items.exists(x, x > 0)");
        assertThat(Replication.qualifyBareIdents("items.exists_one(x, x > 0)", "context"))
                .isEqualTo("context.items.exists_one(x, x > 0)");
        assertThat(Replication.qualifyBareIdents(
                "outer.exists(x, x.inner.exists(x, x > 0) && x > 1)", "context"))
                .isEqualTo("context.outer.exists(x, x.inner.exists(x, x > 0) && x > 1)");
        assertThat(Replication.qualifyBareIdents("name == r\"gate\"", "context"))
                .isEqualTo("context.name == r\"gate\"");
        assertThat(Replication.qualifyBareIdents("name == r\"a\\\" && tons > 0", "context"))
                .isEqualTo("context.name == r\"a\\\" && context.tons > 0");
        assertThat(Replication.qualifyBareIdents("tag == rb\"x\"", "context"))
                .isEqualTo("context.tag == rb\"x\"");
    }

    @Test
    void customHoldRecheckDoesNotSpamZoneTrace() {
        Map<String, Object> doc = baseDoc("custom-hold-zone", "30m");
        List<Map<String, Object>> flow = new ArrayList<>();
        Map<String, Object> src = new LinkedHashMap<>();
        src.put("id", "src");
        src.put("block", "Source");
        src.put("agent", "Job");
        src.put("mode", "historical");
        src.put("arrivals", List.of(Map.of("t", 0, "tons", 10)));
        src.put("next", "gate");
        flow.add(src);
        Map<String, Object> gate = new LinkedHashMap<>();
        gate.put("id", "gate");
        gate.put("block", "Custom");
        gate.put("set", Map.of("flag", true));
        gate.put("onEnter", "false");
        gate.put("next", "sink");
        flow.add(gate);
        flow.add(Map.of("id", "sink", "block", "Sink"));
        doc.put("flow", flow);

        SimResults r = new SimModelCompiler().compile(doc).run(1L, Map.of(), Map.of(), new AtomicBoolean(false));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> zone = (List<Map<String, Object>>) r.entityStats().get("zoneTrace");
        long gateEnters = zone.stream()
                .filter(row -> "gate".equals(String.valueOf(row.get("zone"))) && "enter".equals(row.get("action")))
                .count();
        // One enter into Custom; HOLD_CHECK rechecks must not add more enter rows.
        assertThat(gateEnters).isEqualTo(1L);
        assertThat(r.kpi().getOrDefault("departures", 0.0)).isEqualTo(0.0);
    }

    private static Map<String, Object> baseDoc(String id, String horizon) {
        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("format", "sim-model-v1");
        doc.put("id", id);
        doc.put("version", "1.0.0");
        doc.put("time", Map.of("unit", "min", "horizon", horizon, "tickResolutionMs", 60_000));
        return doc;
    }
}
