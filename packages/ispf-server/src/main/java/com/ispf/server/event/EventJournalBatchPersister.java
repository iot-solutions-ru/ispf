package com.ispf.server.event;

import com.ispf.server.persistence.entity.EventHistoryEntity;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class EventJournalBatchPersister {

    private final EventJournalStore eventJournalStore;

    public EventJournalBatchPersister(EventJournalStore eventJournalStore) {
        this.eventJournalStore = eventJournalStore;
    }

    public void persistBatch(List<EventHistoryEntity> batch) {
        eventJournalStore.appendBatch(batch.stream().map(EventJournalRecord::fromEntity).toList());
    }

    public void replay(EventJournalRecord record) {
        try {
            eventJournalStore.appendOne(record);
        } catch (org.springframework.dao.DuplicateKeyException duplicate) {
            // A previous attempt can commit before the process removes its local file.
            if (!(eventJournalStore instanceof JdbcEventJournalStore jdbc) || !jdbc.alreadyPersisted(record)) {
                throw duplicate;
            }
        }
    }

    public void persistOne(EventHistoryEntity entity) {
        eventJournalStore.appendOne(EventJournalRecord.fromEntity(entity));
    }
}
