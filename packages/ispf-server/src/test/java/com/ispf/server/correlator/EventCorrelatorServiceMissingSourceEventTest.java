package com.ispf.server.correlator;

import com.ispf.core.object.EventDescriptor;
import com.ispf.core.object.EventLevel;
import com.ispf.core.object.ObjectTree;
import com.ispf.core.object.ObjectType;
import com.ispf.core.object.PlatformObject;
import com.ispf.server.automation.AutomationTreeService;
import com.ispf.server.correlator.EventCorrelatorService.CreateCorrelatorRequest;
import com.ispf.server.correlator.EventCorrelatorService.UpdateCorrelatorRequest;
import com.ispf.server.object.ObjectManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EventCorrelatorServiceMissingSourceEventTest {

    private static final String PATH = "root.platform.devices.evt-proof";
    private static final String CORRELATOR_ID = "root.platform.correlators.evt-proof";

    @Mock
    private AutomationTreeService automationTreeService;

    @Mock
    private ObjectManager objectManager;

    @Mock
    private PlatformTransactionManager transactionManager;

    private PlatformObject device;
    private ObjectTree tree;

    @BeforeEach
    void setUp() {
        tree = new ObjectTree();
        device = new PlatformObject("evt-proof", PATH, ObjectType.DEVICE, "evt-proof", "", null);
        tree.register(device);
        lenient().when(objectManager.tree()).thenReturn(tree);
    }

    @Test
    void missingSourceEventIsRejectedBeforeSave() {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service().create(request("noSuchEvent", null, CorrelatorPatternType.COUNT))
        );

        assertEquals("Unknown event: noSuchEvent", exception.getMessage());
        verifyNeverCreated();
    }

    @Test
    void unknownObjectIsRejectedBeforeSave() {
        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service().create(new CreateCorrelatorRequest(
                        "evt-proof",
                        "root.platform.devices.missing",
                        CorrelatorPatternType.COUNT,
                        "alarm",
                        null,
                        0,
                        1,
                        0,
                        0,
                        CorrelatorActionType.SEND_WEBHOOK,
                        "http://127.0.0.1/hook",
                        "",
                        false
                ))
        );

        assertEquals("Unknown object: root.platform.devices.missing", exception.getMessage());
        verifyNeverCreated();
    }

    @Test
    void blankObjectPathSkipsSourceLookup() {
        when(automationTreeService.createCorrelator(
                any(), any(), any(), any(), any(), anyInt(), anyInt(), anyInt(), anyInt(),
                any(), any(), any(), anyBoolean()
        )).thenReturn(sampleCorrelator("alarm", null));

        service().create(new CreateCorrelatorRequest(
                "evt-proof",
                "   ",
                CorrelatorPatternType.COUNT,
                "alarm",
                null,
                0,
                1,
                0,
                0,
                CorrelatorActionType.SEND_WEBHOOK,
                "http://127.0.0.1/hook",
                "",
                false
        ));

        verify(automationTreeService).createCorrelator(
                eq("evt-proof"),
                eq(""),
                eq(CorrelatorPatternType.COUNT),
                eq("alarm"),
                isNull(),
                eq(0),
                eq(1),
                eq(0),
                eq(0),
                eq(CorrelatorActionType.SEND_WEBHOOK),
                eq("http://127.0.0.1/hook"),
                eq(""),
                eq(false)
        );
    }

    @Test
    void declaredEventIsAcceptedAndWhitespaceIsTrimmedOnSave() {
        device.addEvent(new EventDescriptor("alarm", "", null, EventLevel.INFO));
        when(automationTreeService.createCorrelator(
                any(), any(), any(), any(), any(), anyInt(), anyInt(), anyInt(), anyInt(),
                any(), any(), any(), anyBoolean()
        )).thenReturn(sampleCorrelator("alarm", null));

        service().create(new CreateCorrelatorRequest(
                "evt-proof",
                "  " + PATH + "  ",
                CorrelatorPatternType.COUNT,
                "  alarm  ",
                null,
                0,
                1,
                0,
                0,
                CorrelatorActionType.SEND_WEBHOOK,
                "http://127.0.0.1/hook",
                "",
                false
        ));

        ArgumentCaptor<String> pathCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> eventCaptor = ArgumentCaptor.forClass(String.class);
        verify(automationTreeService).createCorrelator(
                eq("evt-proof"),
                pathCaptor.capture(),
                eq(CorrelatorPatternType.COUNT),
                eventCaptor.capture(),
                isNull(),
                eq(0),
                eq(1),
                eq(0),
                eq(0),
                eq(CorrelatorActionType.SEND_WEBHOOK),
                eq("http://127.0.0.1/hook"),
                eq(""),
                eq(false)
        );
        assertEquals(PATH, pathCaptor.getValue());
        assertEquals("alarm", eventCaptor.getValue());
    }

    @Test
    void missingSecondEventIsRejectedForSequence() {
        device.addEvent(new EventDescriptor("first", "", null, EventLevel.INFO));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service().create(request("first", "noSuchSecond", CorrelatorPatternType.SEQUENCE))
        );

        assertEquals("Unknown event: noSuchSecond", exception.getMessage());
        verifyNeverCreated();
    }

    @Test
    void missingSecondEventInChainIsRejected() {
        device.addEvent(new EventDescriptor("first", "", null, EventLevel.INFO));
        device.addEvent(new EventDescriptor("second", "", null, EventLevel.INFO));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service().create(request("first", "second, missing", CorrelatorPatternType.EVENT_CHAIN))
        );

        assertEquals("Unknown event: missing", exception.getMessage());
        verifyNeverCreated();
    }

    @Test
    void updateWithMissingEventIsRejected() {
        when(automationTreeService.getCorrelator(CORRELATOR_ID))
                .thenReturn(sampleCorrelator("alarm", null));

        IllegalArgumentException exception = assertThrows(
                IllegalArgumentException.class,
                () -> service().update(CORRELATOR_ID, new UpdateCorrelatorRequest(
                        null,
                        null,
                        null,
                        "noSuchEvent",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null
                ))
        );

        assertEquals("Unknown event: noSuchEvent", exception.getMessage());
        verify(automationTreeService, never()).updateCorrelator(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()
        );
    }

    @Test
    void updateEnabledOnlyDoesNotRevalidateMissingEvent() {
        when(automationTreeService.getCorrelator(CORRELATOR_ID))
                .thenReturn(sampleCorrelator("gone", null));
        when(automationTreeService.updateCorrelator(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()
        )).thenReturn(sampleCorrelator("gone", null));

        service().update(CORRELATOR_ID, new UpdateCorrelatorRequest(
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                false
        ));

        verify(automationTreeService).updateCorrelator(
                eq(CORRELATOR_ID),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                eq(false)
        );
    }

    @Test
    void updateWithSameEventNameAndDisableDoesNotRevalidateMissingEvent() {
        when(automationTreeService.getCorrelator(CORRELATOR_ID))
                .thenReturn(sampleCorrelator("gone", null));
        when(automationTreeService.updateCorrelator(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()
        )).thenReturn(sampleCorrelator("gone", null));

        // Console always resends eventName with enabled — same value must not re-validate.
        service().update(CORRELATOR_ID, new UpdateCorrelatorRequest(
                null,
                null,
                null,
                "gone",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                false
        ));

        verify(automationTreeService).updateCorrelator(
                eq(CORRELATOR_ID),
                isNull(),
                isNull(),
                isNull(),
                eq("gone"),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                isNull(),
                eq(false)
        );
    }

    @Test
    void alertRaiseEventOnAlertNodeIsAcceptedForDeviceCorrelator() {
        PlatformObject alert = new PlatformObject(
                "raise-proof",
                "root.platform.alert-rules.raise-proof",
                ObjectType.ALERT,
                "raise-proof",
                "",
                null
        );
        alert.addEvent(new EventDescriptor("deviceAlarm", "", null, EventLevel.INFO));
        tree.register(alert);

        when(automationTreeService.createCorrelator(
                any(), any(), any(), any(), any(), anyInt(), anyInt(), anyInt(), anyInt(),
                any(), any(), any(), anyBoolean()
        )).thenReturn(sampleCorrelator("deviceAlarm", null));

        service().create(request("deviceAlarm", null, CorrelatorPatternType.COUNT));

        verify(automationTreeService).createCorrelator(
                eq("evt-proof"),
                eq(PATH),
                eq(CorrelatorPatternType.COUNT),
                eq("deviceAlarm"),
                isNull(),
                eq(0),
                eq(1),
                eq(0),
                eq(0),
                eq(CorrelatorActionType.SEND_WEBHOOK),
                eq("http://127.0.0.1/hook"),
                eq(""),
                eq(false)
        );
    }

    private EventCorrelatorService service() {
        return new EventCorrelatorService(
                automationTreeService,
                null,
                null,
                null,
                null,
                objectManager,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                transactionManager
        );
    }

    private static CreateCorrelatorRequest request(
            String eventName,
            String secondEventName,
            CorrelatorPatternType patternType
    ) {
        int windowSeconds = patternType == CorrelatorPatternType.COUNT ? 0 : 30;
        return new CreateCorrelatorRequest(
                "evt-proof",
                PATH,
                patternType,
                eventName,
                secondEventName,
                windowSeconds,
                1,
                0,
                0,
                CorrelatorActionType.SEND_WEBHOOK,
                "http://127.0.0.1/hook",
                "",
                false
        );
    }

    private static EventCorrelator sampleCorrelator(String eventName, String secondEventName) {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        return new EventCorrelator(
                CORRELATOR_ID,
                "evt-proof",
                PATH,
                CorrelatorPatternType.COUNT,
                eventName,
                secondEventName,
                0,
                1,
                0,
                0,
                CorrelatorActionType.SEND_WEBHOOK,
                "http://127.0.0.1/hook",
                "",
                true,
                null,
                null,
                now,
                now
        );
    }

    private void verifyNeverCreated() {
        verify(automationTreeService, never()).createCorrelator(
                any(),
                any(),
                any(),
                any(),
                any(),
                anyInt(),
                anyInt(),
                anyInt(),
                anyInt(),
                any(),
                any(),
                any(),
                anyBoolean()
        );
    }
}
