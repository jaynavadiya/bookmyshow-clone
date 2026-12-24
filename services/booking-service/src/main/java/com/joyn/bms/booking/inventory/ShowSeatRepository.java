package com.joyn.bms.booking.inventory;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ShowSeatRepository extends JpaRepository<ShowSeat, ShowSeatId> {

    /**
     * An expired hold is reported AVAILABLE straight away (lazy expiry, ADR 0004); the sweeper
     * only tidies the stored state later. current_timestamp is the DB clock, the same clock
     * the hold UPDATE will use, so reads and writes agree on what "expired" means.
     */
    @Query("""
            select new com.joyn.bms.booking.inventory.SeatAvailability(
                s.id.seatId, s.section, s.rowLabel, s.seatNumber, s.price,
                case when s.status = 'HELD' and s.heldUntil < current_timestamp
                     then 'AVAILABLE' else s.status end)
            from ShowSeat s
            where s.id.showId = :showId
            order by s.section, s.rowLabel, s.seatNumber
            """)
    List<SeatAvailability> findAvailability(long showId);
}
