package com.ispf.server.object;

import com.ispf.core.object.EventLevel;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EventLevelJsonTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void namedLevelIsRead() throws Exception {
        assertThat(mapper.readValue("\"DEBUG\"", EventLevel.class)).isEqualTo(EventLevel.DEBUG);
        assertThat(mapper.readValue("\"CRITICAL\"", EventLevel.class)).isEqualTo(EventLevel.CRITICAL);
    }

    @Test
    void numericTextIsRejected() {
        assertRejected("\"0\"");
        assertRejected("\"1\"");
    }

    @Test
    void wrongCaseIsRejected() {
        assertRejected("\"info\"");
    }

    @Test
    void numericTokenIsRejected() {
        assertRejected("0");
        assertRejected("2");
    }

    private void assertRejected(String json) {
        assertThatThrownBy(() -> mapper.readValue(json, EventLevel.class))
                .hasStackTraceContaining("Unknown event level");
    }
}
