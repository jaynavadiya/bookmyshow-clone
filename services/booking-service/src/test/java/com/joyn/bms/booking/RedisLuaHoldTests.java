package com.joyn.bms.booking;

import static com.joyn.bms.booking.BookingTestSupport.assertConcurrentDuplicatesCreateOneBooking;
import static com.joyn.bms.booking.BookingTestSupport.assertPairHoldInvariants;
import static com.joyn.bms.booking.BookingTestSupport.holdBody;
import static com.joyn.bms.booking.BookingTestSupport.holdRequest;
import static com.joyn.bms.booking.BookingTestSupport.raceAll;
import static com.joyn.bms.booking.BookingTestSupport.randomPairBody;
import static com.joyn.bms.booking.BookingTestSupport.seedShow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.joyn.bms.booking.reservation.BookingLifecycle;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

/** Same invariants with the Redis claim gate in front of Postgres, plus the gate's own behaviour. */
@SpringBootTest(properties = "bms.booking.hold-strategy=redis-lua")
@AutoConfigureMockMvc
@Import(TestInfrastructure.class)
class RedisLuaHoldTests {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired StringRedisTemplate redis;
    @Autowired BookingLifecycle lifecycle;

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

    @Test
    void aClaimedSeatIsRejectedEvenWhilePostgresSaysAvailable() throws Exception {
        long showId = seedShow(jdbc, 10);
        redis.opsForValue().set(claimKey(showId, 1), "someone-else:key");

        mvc.perform(holdRequest("bob", UUID.randomUUID().toString(), holdBody(showId, 1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.unavailableSeatIds[0]").value(1));
    }

    @Test
    void aClaimConflictClaimsNoneOfTheOtherSeats() throws Exception {
        long showId = seedShow(jdbc, 10);
        mvc.perform(holdRequest("alice", "alice-key", holdBody(showId, 2))).andExpect(status().isCreated());

        mvc.perform(holdRequest("bob", UUID.randomUUID().toString(), holdBody(showId, 1, 2, 3)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.unavailableSeatIds.length()").value(1))
                .andExpect(jsonPath("$.unavailableSeatIds[0]").value(2));

        assertThat(redis.hasKey(claimKey(showId, 1))).isFalse();
        assertThat(redis.hasKey(claimKey(showId, 3))).isFalse();
        assertThat(redis.opsForValue().get(claimKey(showId, 2))).isEqualTo("alice:alice-key");
    }

    @Test
    void aCancelledBookingsSeatCanBeHeldBySomeoneElseImmediately() throws Exception {
        long showId = seedShow(jdbc, 10);
        String body = mvc.perform(holdRequest("alice", UUID.randomUUID().toString(), holdBody(showId, 1)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID bookingId = UUID.fromString(body.replaceAll(".*\"bookingId\":\"([^\"]+)\".*", "$1"));

        lifecycle.cancel(bookingId, "PAYMENT_FAILED");

        mvc.perform(holdRequest("bob", UUID.randomUUID().toString(), holdBody(showId, 1))).andExpect(status().isCreated());
    }

    @Test
    void postgresStillRejectsWhenRedisHasLostTheClaim() throws Exception {
        long showId = seedShow(jdbc, 10);
        mvc.perform(holdRequest("alice", UUID.randomUUID().toString(), holdBody(showId, 1))).andExpect(status().isCreated());
        assertThat(redis.delete(claimKey(showId, 1))).isTrue();

        mvc.perform(holdRequest("bob", UUID.randomUUID().toString(), holdBody(showId, 1, 2)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.unavailableSeatIds[0]").value(1));

        // Bob passed the gate but lost in Postgres, so his claims were given back.
        assertThat(redis.hasKey(claimKey(showId, 1))).isFalse();
        assertThat(redis.hasKey(claimKey(showId, 2))).isFalse();
    }

    private static String claimKey(long showId, long seatId) {
        return "seatclaim:{" + showId + "}:" + seatId;
    }
}
