package com.ispf.server.object;

import com.ispf.core.object.EventLevel;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class EventLevelJsonTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void namedLevelIsRead() throws Exception {
        assertEquals(EventLevel.DEBUG, mapper.readValue("\"DEBUG\"", EventLevel.class));
        assertEquals(EventLevel.CRITICAL, mapper.readValue("\"CRITICAL\"", EventLevel.class));
    }

    @Test
    void numericTextIsRejected() {
        assertRejected("\"0\"");
        assertRejected("\"1\"");
        assertRejected("\"info\"");
    }

    @Test
    void numericTokenIsRejected() {
        assertRejected("0");
        assertRejected("2");
    }

    private void assertRejected(String json) {
        Exception ex = assertThrows(Exception.class, () -> mapper.readValue(json, EventLevel.class));
        String message = ex.getMessage() == null ? "" : ex.getMessage();
        if (ex.getCause() != null && ex.getCause().getMessage() != null) {
            message = message + " " + ex.getCause().getMessage();
        }
        if (!message.contains("Unknown event level")) {
            throw new AssertionError(message, ex);
        }
    }
}
