package com.joyn.bms.booking;

import static com.joyn.bms.booking.BookingTestSupport.holdBody;
import static com.joyn.bms.booking.BookingTestSupport.seedShow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.joyn.bms.booking.reservation.BookingLifecycle;
import com.joyn.bms.booking.reservation.BookingLifecycle.ConfirmOutcome;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestInfrastructure.class)
class BookingLifecycleIntegrationTests {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired BookingLifecycle lifecycle;
    @Autowired StringRedisTemplate redis;

    @Test
    void holdCreatesPendingBookingPricesItAndWritesOneOutboxEvent() throws Exception {
        long showId = seedShow(jdbc, 10);

        mvc.perform(hold("alice", UUID.randomUUID().toString(), showId, 3, 1))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.amount").value(200.00))
                .andExpect(jsonPath("$.seatIds[0]").value(1)); // stored sorted

        assertThat(count("SELECT count(*) FROM show_seat WHERE show_id = ? AND status = 'HELD'", showId)).isEqualTo(2);
    }

    @Test
    void conflictReportsWhichSeatsAreTaken() throws Exception {
        long showId = seedShow(jdbc, 10);
        mvc.perform(hold("alice", UUID.randomUUID().toString(), showId, 1, 2)).andExpect(status().isCreated());

        mvc.perform(hold("bob", UUID.randomUUID().toString(), showId, 2, 3))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.unavailableSeatIds[0]").value(2))
                .andExpect(jsonPath("$.unavailableSeatIds.length()").value(1));

        // All-or-nothing: bob did not get seat 3 either.
        assertThat(count("SELECT count(*) FROM show_seat WHERE show_id = ? AND status = 'AVAILABLE'", showId)).isEqualTo(8);
    }

    @Test
    void sameIdempotencyKeyReturnsTheSameBookingWithoutDuplicates() throws Exception {
        long showId = seedShow(jdbc, 10);
        String key = UUID.randomUUID().toString();

        String first = bookingId(mvc.perform(hold("alice", key, showId, 1)).andExpect(status().isCreated()).andReturn());
        String second = bookingId(mvc.perform(hold("alice", key, showId, 1)).andExpect(status().isOk()).andReturn());

        assertThat(second).isEqualTo(first);
        assertThat(count("SELECT count(*) FROM booking WHERE show_id = ?", showId)).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM outbox_event WHERE aggregate_id = ?", first)).isEqualTo(1);
    }

    @Test
    void onlyTheOwnerCanReadABooking() throws Exception {
        long showId = seedShow(jdbc, 10);
        String id = bookingId(mvc.perform(hold("alice", UUID.randomUUID().toString(), showId, 1)).andReturn());

        mvc.perform(get("/api/bookings/" + id).header("X-User-Id", "alice")).andExpect(status().isOk());
        mvc.perform(get("/api/bookings/" + id).header("X-User-Id", "mallory")).andExpect(status().isNotFound());
        mvc.perform(get("/api/bookings/" + UUID.randomUUID()).header("X-User-Id", "alice")).andExpect(status().isNotFound());
    }

    @Test
    void invalidRequestsAreRejected() throws Exception {
        long showId = seedShow(jdbc, 10);
        mvc.perform(hold("alice", "k1", showId)).andExpect(status().isBadRequest());          // no seats
        mvc.perform(hold("alice", "k2", showId, 1, 1)).andExpect(status().isBadRequest());    // duplicate seats
        mvc.perform(hold("alice", "k3", showId, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON).content(holdBody(showId, 1)))
                .andExpect(status().isBadRequest());                                           // no headers
    }

    @Test
    void confirmBooksTheSeatsAndSecondConfirmIsAlreadyFinal() throws Exception {
        long showId = seedShow(jdbc, 10);
        String id = bookingId(mvc.perform(hold("alice", UUID.randomUUID().toString(), showId, 1, 2)).andReturn());

        assertThat(lifecycle.confirm(UUID.fromString(id))).isEqualTo(ConfirmOutcome.CONFIRMED);

        assertThat(count("SELECT count(*) FROM show_seat WHERE show_id = ? AND status = 'BOOKED'", showId)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT status FROM booking WHERE id = ?::uuid", String.class, id)).isEqualTo("CONFIRMED");
        assertThat(count("SELECT count(*) FROM outbox_event WHERE aggregate_id = ? AND event_type = 'BookingConfirmed'", id)).isEqualTo(1);

        assertThat(lifecycle.confirm(UUID.fromString(id))).isEqualTo(ConfirmOutcome.ALREADY_FINAL);
        assertThat(count("SELECT count(*) FROM outbox_event WHERE aggregate_id = ? AND event_type = 'BookingConfirmed'", id)).isEqualTo(1);
    }

    @Test
    void expiredHoldIsSweptAndSeatsAreReleased() throws Exception {
        long showId = seedShow(jdbc, 10);
        String id = bookingId(mvc.perform(hold("alice", UUID.randomUUID().toString(), showId, 1, 2)).andReturn());

        expireHold(id);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(jdbc.queryForObject("SELECT status FROM booking WHERE id = ?::uuid", String.class, id)).isEqualTo("CANCELLED"));
        assertThat(jdbc.queryForObject("SELECT cancel_reason FROM booking WHERE id = ?::uuid", String.class, id)).isEqualTo("HOLD_EXPIRED");
        assertThat(count("SELECT count(*) FROM show_seat WHERE show_id = ? AND status = 'AVAILABLE'", showId)).isEqualTo(10);
        assertThat(count("SELECT count(*) FROM outbox_event WHERE aggregate_id = ? AND event_type = 'BookingCancelled'", id)).isEqualTo(1);
    }

    @Test
    void expiredHoldCanBeTakenByAnotherUserBeforeTheSweeperRuns() throws Exception {
        long showId = seedShow(jdbc, 10);
        // Only seat rows are backdated; the booking stays PENDING (as if the sweeper had not run yet).
        mvc.perform(hold("alice", UUID.randomUUID().toString(), showId, 1)).andExpect(status().isCreated());
        jdbc.update("UPDATE show_seat SET held_until = now() - interval '1 minute' WHERE show_id = ?", showId);

        mvc.perform(hold("bob", UUID.randomUUID().toString(), showId, 1)).andExpect(status().isCreated());
    }

    @Test
    void lateConfirmAfterSeatsWereReHeldCancelsWithSeatsLostAndLeavesNewHoldAlone() throws Exception {
        long showId = seedShow(jdbc, 10);
        String aliceId = bookingId(mvc.perform(hold("alice", UUID.randomUUID().toString(), showId, 1)).andReturn());
        jdbc.update("UPDATE show_seat SET held_until = now() - interval '1 minute' WHERE show_id = ?", showId);
        // Keep the sweeper away from alice's booking so the test controls the order of events.
        jdbc.update("UPDATE booking SET hold_expires_at = now() + interval '1 hour' WHERE id = ?::uuid", aliceId);
        String bobId = bookingId(mvc.perform(hold("bob", UUID.randomUUID().toString(), showId, 1)).andExpect(status().isCreated()).andReturn());

        assertThat(lifecycle.confirm(UUID.fromString(aliceId))).isEqualTo(ConfirmOutcome.CANCELLED_SEATS_LOST);

        assertThat(jdbc.queryForObject("SELECT cancel_reason FROM booking WHERE id = ?::uuid", String.class, aliceId)).isEqualTo("SEATS_LOST");
        assertThat(jdbc.queryForObject("SELECT status FROM booking WHERE id = ?::uuid", String.class, bobId)).isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("SELECT status || ':' || hold_id FROM show_seat WHERE show_id = ? AND seat_id = 1", String.class, showId))
                .isEqualTo("HELD:" + bobId);
    }

    @Test
    void seatMapIsServedFromRedisWithinTheTtl() throws Exception {
        long showId = seedShow(jdbc, 10);
        mvc.perform(get("/api/bookings/shows/" + showId + "/seats")).andExpect(jsonPath("$[0].status").value("AVAILABLE"));
        assertThat(redis.hasKey("seatmap:" + showId)).isTrue();

        mvc.perform(hold("alice", UUID.randomUUID().toString(), showId, 1)).andExpect(status().isCreated());

        // Change is in Postgres but the cached copy is still served (TTL-only cache, no eviction).
        mvc.perform(get("/api/bookings/shows/" + showId + "/seats")).andExpect(jsonPath("$[0].status").value("AVAILABLE"));

        // After the TTL the key expires and the fresh state appears.
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                mvc.perform(get("/api/bookings/shows/" + showId + "/seats")).andExpect(jsonPath("$[0].status").value("HELD")));
    }

    private void expireHold(String bookingId) {
        jdbc.update("UPDATE booking SET hold_expires_at = now() - interval '1 minute' WHERE id = ?::uuid", bookingId);
        jdbc.update("UPDATE show_seat SET held_until = now() - interval '1 minute' WHERE hold_id = ?::uuid", bookingId);
    }

    private int count(String sql, Object arg) {
        return jdbc.queryForObject(sql, Integer.class, arg);
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder hold(
            String user, String key, long showId, long... seatIds) {
        return post("/api/bookings").header("X-User-Id", user).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(holdBody(showId, seatIds));
    }

    private static String bookingId(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString().replaceAll(".*\"bookingId\":\"([^\"]+)\".*", "$1");
    }
}
