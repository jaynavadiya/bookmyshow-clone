package com.joyn.bms.booking.inventory;

import com.joyn.bms.booking.catalog.CatalogClient;
import com.joyn.bms.booking.catalog.CatalogSeat;
import com.joyn.bms.messaging.ProcessedEvents;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Creates the per-show seat inventory when a show is scheduled. */
@Service
public class ShowInventoryInitializer {

    private static final Logger log = LoggerFactory.getLogger(ShowInventoryInitializer.class);

    private final CatalogClient catalog;
    private final ProcessedEvents processedEvents;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    ShowInventoryInitializer(CatalogClient catalog, ProcessedEvents processedEvents, JdbcTemplate jdbc,
                             TransactionTemplate tx) {
        this.catalog = catalog;
        this.processedEvents = processedEvents;
        this.jdbc = jdbc;
        this.tx = tx;
    }

    public void initialize(UUID eventId, long showId) {
        // Network call BEFORE the transaction: otherwise a DB connection would sit idle (and the
        // pool shrink) for as long as catalog takes to answer. If this throws, nothing was
        // written, the listener fails, and Kafka redelivers the event (retried by the error handler).
        List<CatalogSeat> seats = catalog.fetchSeats(showId);

        tx.executeWithoutResult(status -> {
            // Same transaction as the inserts: "processed" and "inventory exists" commit together.
            if (!processedEvents.markIfFirst(eventId)) {
                log.info("Duplicate event {} for show {}, skipping", eventId, showId);
                return;
            }
            insertSeats(showId, seats);
            log.info("Created inventory of {} seats for show {}", seats.size(), showId);
        });
    }

    private void insertSeats(long showId, List<CatalogSeat> seats) {
        // ON CONFLICT DO NOTHING: a second line of defence if the same show is ever initialised twice.
        jdbc.batchUpdate("""
                INSERT INTO show_seat (show_id, seat_id, section, row_label, seat_number, price)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT DO NOTHING
                """, new BatchPreparedStatementSetter() {
            @Override
            public void setValues(PreparedStatement ps, int i) throws SQLException {
                CatalogSeat seat = seats.get(i);
                ps.setLong(1, showId);
                ps.setLong(2, seat.seatId());
                ps.setString(3, seat.section());
                ps.setString(4, seat.row());
                ps.setInt(5, seat.number());
                ps.setBigDecimal(6, seat.price());
            }

            @Override
            public int getBatchSize() {
                return seats.size();
            }
        });
    }
}
