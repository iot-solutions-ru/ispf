package com.ispf.server.application.data;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ApplicationMessageRelayTest {

    @ParameterizedTest
    @ValueSource(strings = {"success", "retry", "failure"})
    void lateCompletionCannotFinishOrReleaseANewerClaim(String outcome) throws Exception {
        var db = new EmbeddedDatabaseBuilder().generateUniqueName(true).setType(EmbeddedDatabaseType.H2).build();
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            JdbcTemplate jdbc = new JdbcTemplate(db);
            ApplicationMessageRelay relay = new ApplicationMessageRelay(jdbc);
            relay.ensureTables();
            String id = relay.enqueue("plant", "sap", "late", "{}");
            var first = workers.submit(() -> relay.relayOnce((app, connector, message, body) -> {
                entered.countDown();
                try {
                    assertTrue(release.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException ex) {
                    throw new AssertionError(ex);
                }
                switch (outcome) {
                    case "retry" -> throw new RetryableOutboxDelivery("late retry");
                    case "failure" -> throw new IllegalStateException("late failure");
                    default -> { }
                }
            }));
            try {
                assertTrue(entered.await(10, TimeUnit.SECONDS));
                jdbc.update("UPDATE application_outbox SET claimed_until = TIMESTAMP '2001-01-01 00:00:00' WHERE id=?", id);
                assertEquals(1, relay.relayOnce((app, connector, message, body) -> {
                    release.countDown();
                    try {
                        assertEquals(0, first.get(10, TimeUnit.SECONDS));
                    } catch (Exception ex) {
                        throw new AssertionError(ex);
                    }
                    assertEquals("PENDING", relay.status(id));
                    assertEquals(0, relay.findMessage(app, connector, message).orElseThrow().attempts());
                    assertEquals(0, relay.relayOnce((a, c, m, b) -> {
                        throw new AssertionError("the newer attempt is still delivering");
                    }));
                }));
                assertEquals("SENT", relay.status(id));
            } finally {
                release.countDown();
            }
        } finally {
            db.shutdown();
        }
    }

    @Test
    void outageKeepsTheMessageAndADuplicateInboxIsIgnored() {
        JdbcTemplate jdbc = new JdbcTemplate(new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2).build());
        ApplicationMessageRelay relay = new ApplicationMessageRelay(jdbc);
        relay.ensureTables();
        String id = relay.enqueue("plant", "sap", "m-1", "{\"qty\":1}");
        assertEquals(0, relay.relayOnce((app, connector, message, body) -> {
            throw new IllegalStateException("down");
        }));
        assertEquals("PENDING", relay.status(id));
        assertEquals(1, relay.relayOnce((app, connector, message, body) -> { }));
        assertEquals("SENT", relay.status(id));
        assertTrue(relay.acceptInbox("sap", "ext-1"));
        assertFalse(relay.acceptInbox("sap", "ext-1"));
    }

    @Test
    void fifthFailureMovesTheRowToTheDeadLetter() {
        JdbcTemplate jdbc = new JdbcTemplate(new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2).build());
        ApplicationMessageRelay relay = new ApplicationMessageRelay(jdbc);
        relay.ensureTables();
        String id = relay.enqueue("plant", "sap", "m-2", "{}");
        for (int i = 0; i < 5; i++) {
            relay.relayOnce((app, connector, message, body) -> {
                throw new IllegalStateException("down");
            });
        }
        assertEquals("DLQ", relay.status(id));
    }

    @Test
    void receiverOutageStaysPendingWithoutDeadLetter() {
        JdbcTemplate jdbc = new JdbcTemplate(new EmbeddedDatabaseBuilder().setType(EmbeddedDatabaseType.H2).build());
        ApplicationMessageRelay relay = new ApplicationMessageRelay(jdbc);
        relay.ensureTables();
        String id = relay.enqueue("plant", "sap", "m-outage", "{}");
        for (int i = 0; i < 30; i++) {
            assertEquals(0, relay.relayOnce((app, connector, message, body) -> {
                throw new RetryableOutboxDelivery("down");
            }));
        }
        assertEquals("PENDING", relay.status(id));
        assertEquals(1, relay.relayOnce((app, connector, message, body) -> { }));
        assertEquals("SENT", relay.status(id));
    }
}
