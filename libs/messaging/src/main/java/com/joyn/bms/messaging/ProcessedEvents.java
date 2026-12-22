package com.joyn.bms.messaging;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Idempotent-consumer guard backed by the processed_event table. */
public class ProcessedEvents {

    private final JdbcTemplate jdbc;

    public ProcessedEvents(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * @return true if this is the first time the event is seen (caller should handle it), false for a duplicate.
     *
     * MANDATORY: the id insert and the business effects must commit or roll back together. If they
     * didn't, a crash could record "processed" without the work done, and the event would be lost.
     * ON CONFLICT DO NOTHING makes the check-and-insert atomic even for concurrent duplicates.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markIfFirst(UUID eventId) {
        return jdbc.update("INSERT INTO processed_event (event_id) VALUES (?) ON CONFLICT DO NOTHING", eventId) == 1;
    }
}
