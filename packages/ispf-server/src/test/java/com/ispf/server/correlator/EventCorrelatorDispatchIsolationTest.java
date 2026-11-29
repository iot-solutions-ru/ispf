package com.ispf.server.correlator;

import com.ispf.core.object.EventLevel;
import com.ispf.core.object.ObjectEvent;
import com.ispf.server.automation.AutomationRuleIndex;
import com.ispf.server.event.RecentEventCache;
import com.ispf.server.object.ObjectManager;
import com.ispf.server.platform.AutomationMetricsRecorder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class EventCorrelatorDispatchIsolationTest {

    private static final String OBJECT_PATH = "root.platform.devices.correlator-dispatch-probe";

    @Autowired
    private EventCorrelatorService correlatorService;

    @Autowired
    private ObjectManager objectManager;

    @Autowired
    private AutomationRuleIndex ruleIndex;

    @Autowired
    private RecentEventCache recentEventCache;

    @Autowired
    private AutomationMetricsRecorder automationMetricsRecorder;

    @Test
    @Transactional
    void usesEventTimeForLastTriggeredAt() {
        EventCorrelator created = index(correlator("timed", "probe-time", "true"));
        rememberEvent("probe-time");
        Instant eventTime = Instant.parse("2099-06-01T12:00:00Z");

        correlatorService.processEventFired(OBJECT_PATH, "probe-time", eventTime);

        assertThat(correlatorService.get(created.id()).lastTriggeredAt()).isEqualTo(eventTime);
    }

    @Test
    @Transactional
    void siblingCommitsWhenPeerFilterFailsInOwnTransaction() {
        // Compiles (passes create validation) but throws at eval — sibling isolation.
        EventCorrelator broken = index(correlator("tx-bad", "probe-tx", "int(\"x\") > 0"));
        EventCorrelator healthy = index(correlator("tx-good", "probe-tx", "true"));
        rememberEvent("probe-tx");

        correlatorService.processEventFired(OBJECT_PATH, "probe-tx");

        assertThat(correlatorService.get(broken.id()).lastTriggeredAt()).isNull();
        assertThat(correlatorService.get(healthy.id()).lastTriggeredAt()).isNotNull();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void failedSetVariableIsStoredOnTheCorrelator() {
        EventCorrelator created = index(new EventCorrelatorService.CreateCorrelatorRequest(
                "act-bad",
                OBJECT_PATH,
                CorrelatorPatternType.COUNT,
                "probe-action",
                null,
                60,
                1,
                0,
                0,
                CorrelatorActionType.SEND_WEBHOOK,
                "http://127.0.0.1:9/hook",
                "true",
                true
        ));
        rememberEvent("probe-action");
        long before = ((Number) automationMetricsRecorder.automationSnapshot().get("correlatorErrorsTotal")).longValue();

        try {
            correlatorService.processEventFired(OBJECT_PATH, "probe-action");

            EventCorrelator after = correlatorService.get(created.id());
            assertThat(after.lastTriggeredAt()).isNotNull();
            assertThat(after.lastActionError()).isNotBlank();
        } finally {
            correlatorService.delete(created.id());
        }
        long errors = ((Number) automationMetricsRecorder.automationSnapshot().get("correlatorErrorsTotal")).longValue();
        assertThat(errors).isGreaterThan(before);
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
        return correlator(name, eventName, filter, "http://127.0.0.1:9/hook");
    }

    private static EventCorrelatorService.CreateCorrelatorRequest correlator(
            String name,
            String eventName,
            String filter,
            String actionTarget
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
                actionTarget,
                filter,
                true
        );
    }

    private void rememberEvent(String eventName) {
        recentEventCache.append(ObjectEvent.of(OBJECT_PATH, eventName, EventLevel.INFO, null, Instant.now()));
    }
}
