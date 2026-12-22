package com.joyn.bms.booking;

import static com.joyn.bms.booking.BookingTestSupport.holdBody;
import static com.joyn.bms.booking.BookingTestSupport.seedShow;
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
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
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

        List<Integer> statuses = raceAll(100, i -> holdBody(showId, 5));

        assertThat(statuses.stream().filter(s -> s == 201).count()).isEqualTo(1);
        assertThat(statuses.stream().filter(s -> s == 409).count()).isEqualTo(99);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking WHERE show_id = ?", Integer.class, showId)).isEqualTo(1);
    }

    @Test
    void randomOverlappingPairsNeverDoubleHoldASeat() throws Exception {
        long showId = seedShow(jdbc, 10);

        List<Integer> statuses = raceAll(200, i -> {
            var rnd = ThreadLocalRandom.current();
            long a = rnd.nextInt(1, 11);
            long b;
            do {
                b = rnd.nextInt(1, 11);
            } while (b == a);
            return holdBody(showId, a, b);
        });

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

    @Test
    void concurrentRequestsWithTheSameIdempotencyKeyCreateOneBooking() throws Exception {
        long showId = seedShow(jdbc, 10);
        String key = UUID.randomUUID().toString();

        List<String> bodies = new ArrayList<>();
        List<Integer> statuses = new ArrayList<>();
        runAtOnce(10, i -> {
            var result = mvc.perform(post("/api/bookings").header("X-User-Id", "same-user").header("Idempotency-Key", key)
                    .contentType(MediaType.APPLICATION_JSON).content(holdBody(showId, 1, 2))).andReturn().getResponse();
            synchronized (bodies) {
                bodies.add(result.getContentAsString());
                statuses.add(result.getStatus());
            }
        });

        assertThat(statuses).allMatch(s -> s == 200 || s == 201);
        assertThat(bodies.stream().map(b -> b.replaceAll(".*\"bookingId\":\"([^\"]+)\".*", "$1")).distinct()).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM booking WHERE show_id = ?", Integer.class, showId)).isEqualTo(1);
    }

    /** Fires {@code n} hold requests at once (distinct users and keys); returns the HTTP statuses. */
    private List<Integer> raceAll(int n, java.util.function.IntFunction<String> bodyFor) throws Exception {
        List<Integer> statuses = new ArrayList<>();
        runAtOnce(n, i -> {
            int status = mvc.perform(post("/api/bookings").header("X-User-Id", "user-" + i)
                    .header("Idempotency-Key", UUID.randomUUID().toString())
                    .contentType(MediaType.APPLICATION_JSON).content(bodyFor.apply(i))).andReturn().getResponse().getStatus();
            synchronized (statuses) {
                statuses.add(status);
            }
        });
        return statuses;
    }

    interface Task {
        void run(int i) throws Exception;
    }

    /** Starts n virtual threads that all wait on a start gate, so requests really collide. */
    private static void runAtOnce(int n, Task task) throws Exception {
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
