package com.ispf.server.event;

import com.ispf.server.history.TimescaleHypertableInitializer;
import com.ispf.server.relational.H2Dialect;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class DurableJdbcReplayTest {
    @Test
    void replayAfterCommitKeepsOneRowAndRejectsAnUnrelatedCollision() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        var jdbc = new JdbcTemplate(ds);
        jdbc.execute("""
                CREATE TABLE event_history (
                    id VARCHAR PRIMARY KEY, object_path VARCHAR, event_name VARCHAR,
                    level VARCHAR, payload_json VARCHAR, occurred_at TIMESTAMP)
                """);
        var store = new JdbcEventJournalStore(jdbc, mock(EventHistoryRecordCounter.class),
                mock(TimescaleHypertableInitializer.class), new H2Dialect(), new DataSourceTransactionManager(ds));
        var persister = new EventJournalBatchPersister(store);
        var event = new EventJournalRecord("e1", "root.pump", "trip", "WARN", "{}", Instant.now());
        store.appendOne(event);
        persister.replay(event);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM event_history", Integer.class)).isEqualTo(1);
        var changed = new EventJournalRecord("e1", "root.pump", "trip", "WARN", "[]", event.occurredAt());
        assertThatThrownBy(() -> persister.replay(changed)).isInstanceOf(DuplicateKeyException.class);
        var other = new EventJournalRecord("e1", "root.other", "trip", "WARN", "{}", event.occurredAt());
        assertThatThrownBy(() -> persister.replay(other)).isInstanceOf(DuplicateKeyException.class);
    }
}
