package com.ispf.server.correlator;

import com.ispf.server.automation.AutomationRuleIndex;
import com.ispf.server.object.ObjectManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class EventCorrelatorPayloadParseTest {

    private static final String OBJECT_PATH = "root.platform.devices.correlator-payload-probe";

    @Autowired
    private EventCorrelatorService correlatorService;

    @Autowired
    private ObjectManager objectManager;

    @Autowired
    private AutomationRuleIndex ruleIndex;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    void unreadablePayloadDoesNotTriggerAndDoesNotBlockSiblings() {
        // Filter forces a payload parse; blank filter skips parse when objectPath matches.
        EventCorrelator broken = index("bad-payload", "probe-bad", "true");
        EventCorrelator healthy = index("good-payload", "probe-bad", "");
        insertJournal("probe-bad", "{not-json");

        correlatorService.processEventFired(OBJECT_PATH, "probe-bad");

        assertThat(correlatorService.get(broken.id()).lastTriggeredAt()).isNull();
        assertThat(correlatorService.get(healthy.id()).lastTriggeredAt()).isNotNull();
    }

    @Test
    void blankPayloadStaysAnEmptyMap() {
        EventCorrelator created = index("blank-payload", "probe-blank", "true");
        insertJournal("probe-blank", "");

        correlatorService.processEventFired(OBJECT_PATH, "probe-blank");

        assertThat(correlatorService.get(created.id()).lastTriggeredAt()).isNotNull();
    }

    private EventCorrelator index(String name, String eventName, String filter) {
        CorrelatorTestEvents.ensure(objectManager, OBJECT_PATH, eventName);
        EventCorrelator created = correlatorService.create(new EventCorrelatorService.CreateCorrelatorRequest(
                name,
                OBJECT_PATH,
                CorrelatorPatternType.COUNT,
                eventName,
                null,
                60,
                1,
                0,
                0,
                CorrelatorActionType.SEND_WEBHOOK,
                "http://127.0.0.1:9/hook",
                filter,
                true
        ));
        ruleIndex.addCorrelator(created);
        return created;
    }

    private void insertJournal(String eventName, String payloadJson) {
        jdbcTemplate.update(
                """
                        INSERT INTO event_history (id, object_path, event_name, level, payload_json, occurred_at)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """,
                UUID.randomUUID().toString(),
                OBJECT_PATH,
                eventName,
                "INFO",
                payloadJson,
                Timestamp.from(Instant.parse("2099-01-01T00:00:00Z"))
        );
    }
}
