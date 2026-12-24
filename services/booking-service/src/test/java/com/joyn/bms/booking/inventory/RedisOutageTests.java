package com.joyn.bms.booking.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;

import com.joyn.bms.booking.common.BookingProperties;
import com.joyn.bms.booking.common.BookingProperties.HoldStrategy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

/** With Redis down, holds and seat maps keep working from Postgres. No containers needed. */
class RedisOutageTests {

    private final StringRedisTemplate deadRedis = mock(StringRedisTemplate.class, call -> {
        throw new RedisConnectionFailureException("down");
    });

    @Test
    void claimGateLetsRequestsThroughToPostgres() {
        var gate = new RedisSeatClaimGate(deadRedis);

        assertThat(gate.tryClaim(1, "alice:k", List.of(1L, 2L), Duration.ofSeconds(30))).isEmpty();
        assertThatCode(() -> gate.release(1, "alice:k", List.of(1L, 2L))).doesNotThrowAnyException();
    }

    @Test
    void simultaneousSeatMapMissesQueryTheDatabaseOnce() throws Exception {
        var props = new BookingProperties(Duration.ofMinutes(10), Duration.ofSeconds(2), Duration.ofSeconds(30), HoldStrategy.POSTGRES);
        var cache = new SeatMapCache(deadRedis, props);
        var dbQueries = new AtomicInteger();

        List<Future<byte[]>> results = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 200; i++) {
                results.add(pool.submit(() -> cache.get(1, () -> {
                    dbQueries.incrementAndGet();
                    sleep(100); // long enough for the other callers to pile up on the same miss
                    return "[]";
                })));
            }
        }

        for (var result : results) {
            assertThat(result.get()).asString().isEqualTo("[]");
        }
        assertThat(dbQueries).hasValue(1);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
