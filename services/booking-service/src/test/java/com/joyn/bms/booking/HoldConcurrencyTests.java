package com.joyn.bms.booking;

import static com.joyn.bms.booking.BookingTestSupport.assertConcurrentDuplicatesCreateOneBooking;
import static com.joyn.bms.booking.BookingTestSupport.assertPairHoldInvariants;
import static com.joyn.bms.booking.BookingTestSupport.holdBody;
import static com.joyn.bms.booking.BookingTestSupport.raceAll;
import static com.joyn.bms.booking.BookingTestSupport.randomPairBody;
import static com.joyn.bms.booking.BookingTestSupport.seedShow;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** The core invariant: a seat is never held by two bookings, however many requests race for it. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestInfrastructure.class)
class HoldConcurrencyTests {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    @Test
    void hundredUsersRacingForTheSameSeatYieldExactlyOneWinner() throws Exception {
        long showId = seedShow(jdbc, 10);

        List<Integer> statuses = raceAll(mvc, 100, i -> holdBody(showId, 5));

        assertThat(statuses.stream().filter(s -> s == 201).count()).isEqualTo(1);
        assertThat(statuses.stream().filter(s -> s == 409).count()).isEqualTo(99);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking WHERE show_id = ?", Integer.class, showId)).isEqualTo(1);
    }

    @Test
    void randomOverlappingPairsNeverDoubleHoldASeat() throws Exception {
        long showId = seedShow(jdbc, 10);

        List<Integer> statuses = raceAll(mvc, 200, i -> randomPairBody(showId, 10));

        assertPairHoldInvariants(jdbc, showId, statuses);
    }

    @Test
    void concurrentRequestsWithTheSameIdempotencyKeyCreateOneBooking() throws Exception {
        assertConcurrentDuplicatesCreateOneBooking(mvc, jdbc, seedShow(jdbc, 10));
    }
}
