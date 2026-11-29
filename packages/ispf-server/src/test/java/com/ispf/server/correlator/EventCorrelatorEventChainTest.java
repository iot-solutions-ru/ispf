package com.ispf.server.correlator;

import com.ispf.server.automation.AutomationRuleIndex;
import com.ispf.server.object.ObjectManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
class EventCorrelatorEventChainTest {

    @Autowired
    private EventCorrelatorService correlatorService;

    @Autowired
    private ObjectManager objectManager;

    @Autowired
    private AutomationRuleIndex ruleIndex;

    @Test
    @Transactional
    void eventChainTriggersOnlyInOrderWithinWindow() {
        String path = "root.platform.singleton-blueprints.mes-platform-hub-v1";
        CorrelatorTestEvents.ensure(objectManager, path, "stepA", "stepB,stepC");
        EventCorrelator created = correlatorService.create(new EventCorrelatorService.CreateCorrelatorRequest(
                "Test event chain",
                path,
                CorrelatorPatternType.EVENT_CHAIN,
                "stepA",
                "stepB,stepC",
                120,
                1,
                0,
                0,
                CorrelatorActionType.SEND_WEBHOOK,
                "http://127.0.0.1:9/hook",
                true
        ));
        ruleIndex.addCorrelator(created);

        correlatorService.processEventFired("root.platform.singleton-blueprints.mes-platform-hub-v1", "stepA");
        assertThat(correlatorService.get(created.id()).lastTriggeredAt()).isNull();

        correlatorService.processEventFired("root.platform.singleton-blueprints.mes-platform-hub-v1", "stepC");
        assertThat(correlatorService.get(created.id()).lastTriggeredAt()).isNull();

        correlatorService.processEventFired("root.platform.singleton-blueprints.mes-platform-hub-v1", "stepB");
        assertThat(correlatorService.get(created.id()).lastTriggeredAt()).isNull();

        correlatorService.processEventFired("root.platform.singleton-blueprints.mes-platform-hub-v1", "stepC");
        assertThat(correlatorService.get(created.id()).lastTriggeredAt()).isNotNull();
    }
}
