package com.ispf.server.sim;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;
import static org.junit.jupiter.api.Assertions.*;

class SimReplayControllerTest {
    private final ObjectMapper json = new ObjectMapper();
    private final String model = """
            {"flow":[{"id":"orders","block":"Source","arrivals":[
              {"t":0,"lot":"A"},{"t":5,"lot":"B"},{"t":10,"lot":"C"}]}]}
            """;

    @Test void reordersAndKeepsAttributes() {
        var doc = json.readTree(model);
        var plan = json.readTree("""
                {"result":{"rows":[{"id":0,"start":23},{"id":2,"start":12}]}}
                """);
        SimReplayController.applyStarts(doc,"orders",plan);
        assertEquals(json.readTree("""
                [{"t":12,"lot":"C"},{"t":23,"lot":"A"}]
                """),doc.at("/flow/0/arrivals"));
    }

    @Test void rejectsInvalidAssignments() {
        for (String assignments : new String[]{"", "{\"id\":2,\"start\":1}", "{\"id\":9,\"start\":23}",
                "{\"id\":0,\"start\":0},{\"id\":0,\"start\":10}"}) {
            var plan = json.readTree("{\"result\":{\"rows\":["+assignments+"]}}");
            assertThrows(ResponseStatusException.class, () ->
                    SimReplayController.applyStarts(json.readTree(model),"orders",plan));
        }
    }
}
