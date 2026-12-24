package com.joyn.bms.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.IntFunction;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Helpers shared by the integration tests. Every test gets its own show so tests never interfere. */
final class BookingTestSupport {

    private static final AtomicLong NEXT_SHOW_ID = new AtomicLong(1_000);

    private BookingTestSupport() {}

    /** Inserts a show with {@code seats} AVAILABLE seats (ids 1..n, price 100.00) straight into show_seat. */
    static long seedShow(JdbcTemplate jdbc, int seats) {
        long showId = NEXT_SHOW_ID.incrementAndGet();
        jdbc.update("""
                INSERT INTO show_seat (show_id, seat_id, section, row_label, seat_number, price)
                SELECT ?, n, 'Gold', 'A', n, 100.00 FROM generate_series(1, ?) AS n
                """, showId, seats);
        return showId;
    }

    static String holdBody(long showId, long... seatIds) {
        StringBuilder ids = new StringBuilder();
        for (long id : seatIds) {
            ids.append(ids.isEmpty() ? "" : ",").append(id);
        }
        return "{\"showId\":" + showId + ",\"seatIds\":[" + ids + "]}";
    }

    static MockHttpServletRequestBuilder holdRequest(String user, String key, String body) {
        return post("/api/bookings").header("X-User-Id", user).header("Idempotency-Key", key)
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /** A request for two different seats out of 1..{@code seats}, so requests overlap in random ways. */
    static String randomPairBody(long showId, int seats) {
        var rnd = ThreadLocalRandom.current();
        long a = rnd.nextInt(1, seats + 1);
        long b;
        do {
            b = rnd.nextInt(1, seats + 1);
        } while (b == a);
        return holdBody(showId, a, b);
    }

    /** Fires {@code n} hold requests at once (distinct users and keys); returns the HTTP statuses. */
    static List<Integer> raceAll(MockMvc mvc, int n, IntFunction<String> bodyFor) throws Exception {
        List<Integer> statuses = new ArrayList<>();
        runAtOnce(n, i -> {
            int status = mvc.perform(holdRequest("user-" + i, UUID.randomUUID().toString(), bodyFor.apply(i)))
                    .andReturn().getResponse().getStatus();
            synchronized (statuses) {
                statuses.add(status);
            }
        });
        return statuses;
    }

    /** 10 concurrent copies of one request (same user and key) must all see the single booking it creates. */
    static void assertConcurrentDuplicatesCreateOneBooking(MockMvc mvc, JdbcTemplate jdbc, long showId) throws Exception {
        String key = UUID.randomUUID().toString();

        List<String> bodies = new ArrayList<>();
        List<Integer> statuses = new ArrayList<>();
        runAtOnce(10, i -> {
            var result = mvc.perform(holdRequest("same-user", key, holdBody(showId, 1, 2))).andReturn().getResponse();
            synchronized (bodies) {
                bodies.add(result.getContentAsString());
                statuses.add(result.getStatus());
            }
        });

        assertThat(statuses).allMatch(s -> s == 200 || s == 201);
        assertThat(bodies.stream().map(b -> b.replaceAll(".*\"bookingId\":\"([^\"]+)\".*", "$1")).distinct()).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking WHERE show_id = ?", Integer.class, showId)).isEqualTo(1);
    }

    /** After a race of two-seat requests: clean responses only, and no seat in two bookings. */
    static void assertPairHoldInvariants(JdbcTemplate jdbc, long showId, List<Integer> statuses) {
        // Every response is a clean success or conflict: no 500s (deadlocks, constraint errors...).
        assertThat(statuses).allMatch(s -> s == 201 || s == 409);

        // Each HELD seat points at exactly one PENDING booking that lists it.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM show_seat s
                WHERE s.show_id = ? AND s.status = 'HELD'
                  AND (SELECT count(*) FROM booking b JOIN booking_seat bs ON bs.booking_id = b.id
                       WHERE b.id = s.hold_id AND b.status = 'PENDING' AND bs.seat_id = s.seat_id) <> 1
                """, Integer.class, showId)).isZero();

        // No seat appears in two PENDING bookings, and the totals line up.
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM (
                    SELECT bs.seat_id FROM booking b JOIN booking_seat bs ON bs.booking_id = b.id
                    WHERE b.show_id = ? AND b.status = 'PENDING' GROUP BY bs.seat_id HAVING count(*) > 1) dup
                """, Integer.class, showId)).isZero();
        Integer held = jdbc.queryForObject("SELECT count(*) FROM show_seat WHERE show_id = ? AND status = 'HELD'", Integer.class, showId);
        Integer inPending = jdbc.queryForObject("""
                SELECT count(*) FROM booking b JOIN booking_seat bs ON bs.booking_id = b.id
                WHERE b.show_id = ? AND b.status = 'PENDING'
                """, Integer.class, showId);
        assertThat(held).isEqualTo(inPending).isEqualTo(statuses.stream().filter(s -> s == 201).count() * 2);
    }

    interface Task {
        void run(int i) throws Exception;
    }

    /** Starts n virtual threads that all wait on a start gate, so requests really collide. */
    static void runAtOnce(int n, Task task) throws Exception {
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int idx = i;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    task.run(idx);
                    return null;
                }));
            }
            ready.await();
            go.countDown();
            for (Future<?> f : futures) {
                f.get();
            }
        }
    }
}
