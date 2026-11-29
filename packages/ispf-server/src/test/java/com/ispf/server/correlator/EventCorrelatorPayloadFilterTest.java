package com.ispf.server.correlator;

import com.ispf.core.object.EventLevel;
import com.ispf.core.object.ObjectEvent;
import com.ispf.server.automation.AutomationRuleIndex;
import com.ispf.server.event.RecentEventCache;
import com.ispf.server.object.ObjectManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class EventCorrelatorPayloadFilterTest {

    private static final String OBJECT_PATH = "root.platform.devices.correlator-filter-probe";

    @Autowired
    private EventCorrelatorService correlatorService;

    @Autowired
    private ObjectManager objectManager;

    @Autowired
    private AutomationRuleIndex ruleIndex;

    @Autowired
    private RecentEventCache recentEventCache;

    @Test
    @Transactional
    void uncomputablePayloadFilterDoesNotTriggerAndDoesNotBlockSiblings() {
        // Compiles (passes create validation) but throws at eval — sibling isolation.
        EventCorrelator broken = index(correlator("bad-filter", "probe", "int(\"x\") > 0"));
        EventCorrelator healthy = index(correlator("good-filter", "probe", "true"));
        rememberEvent("probe");

        correlatorService.processEventFired(OBJECT_PATH, "probe");

        assertThat(correlatorService.get(broken.id()).lastTriggeredAt()).isNull();
        assertThat(correlatorService.get(healthy.id()).lastTriggeredAt()).isNotNull();
    }

    @Test
    @Transactional
    void falsePayloadFilterStillSkipsTheEvent() {
        EventCorrelator created = index(correlator("false-filter", "probe-false", "1 > 2"));
        rememberEvent("probe-false");

        correlatorService.processEventFired(OBJECT_PATH, "probe-false");

        assertThat(correlatorService.get(created.id()).lastTriggeredAt()).isNull();
    }

    private EventCorrelator index(EventCorrelatorService.CreateCorrelatorRequest request) {
        CorrelatorTestEvents.ensure(objectManager, request.objectPath(), request.eventName(), request.secondEventName());
        EventCorrelator created = correlatorService.create(request);
        ruleIndex.addCorrelator(created);
        return created;
    }

    private static EventCorrelatorService.CreateCorrelatorRequest correlator(
            String name,
            String eventName,
            String filter
    ) {
        return new EventCorrelatorService.CreateCorrelatorRequest(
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
        );
    }

    private void rememberEvent(String eventName) {
        recentEventCache.append(ObjectEvent.of(OBJECT_PATH, eventName, EventLevel.INFO, null, Instant.now()));
    }
}
