package com.joyn.bms.booking.inventory;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.joyn.bms.booking.common.BookingProperties;
import java.nio.charset.StandardCharsets;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Cache-aside for the seat-map response (JSON string under {@code seatmap:{showId}}).
 *
 * TTL-only on purpose, with NO eviction when seats change. During an on-sale every hold would
 * evict the key, so the cache would almost never hit and thousands of browsers polling the map
 * would hammer Postgres. A couple of seconds of staleness is fine: the seat map is only a
 * browsing aid, and the hold itself is validated against Postgres (ADR 0004).
 *
 * Two levels: a small in-memory copy per instance, then Redis, then the DB. A 5,000-seat map is
 * ~470 KB; with Redis alone every request pulled its own copy, which at 400 req/s ran the heap out
 * and timed Redis out, sending everyone to the DB at once (load-test-results.md). The in-memory
 * level also loads a show only once however many requests miss together ("single flight").
 *
 * The cache must never break the endpoint: any Redis failure is logged and we read the DB instead.
 */
@Component
public class SeatMapCache {

    private static final Logger log = LoggerFactory.getLogger(SeatMapCache.class);

    private final StringRedisTemplate redis;
    private final BookingProperties props;
    private final Cache<Long, byte[]> local;

    SeatMapCache(StringRedisTemplate redis, BookingProperties props) {
        this.redis = redis;
        this.props = props;
        this.local = Caffeine.newBuilder().expireAfterWrite(props.seatmapLocalCacheTtl()).maximumSize(50).build();
    }

    /** @param loader reads the DB; may return null (nothing to show), which is not cached. */
    public byte[] get(long showId, Supplier<String> loader) {
        // Caffeine runs this function once per key; concurrent callers for the same show wait for its result.
        return local.get(showId, id -> {
            String json = getFromRedis(id, loader);
            return json == null ? null : json.getBytes(StandardCharsets.UTF_8);
        });
    }

    private String getFromRedis(long showId, Supplier<String> loader) {
        String key = "seatmap:" + showId;
        try {
            String cached = redis.opsForValue().get(key);
            if (cached != null) {
                return cached;
            }
        } catch (DataAccessException e) {
            log.warn("Seat-map cache read failed, falling back to the database: {}", e.toString());
        }

        String fresh = loader.get();
        if (fresh != null) {
            try {
                redis.opsForValue().set(key, fresh, props.seatmapCacheTtl());
            } catch (DataAccessException e) {
                log.warn("Seat-map cache write failed: {}", e.toString());
            }
        }
        return fresh;
    }
}
