package com.joyn.bms.booking.inventory;

import com.joyn.bms.booking.common.BookingProperties;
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
 * The cache must never break the endpoint: any Redis failure is logged and we read the DB instead.
 */
@Component
public class SeatMapCache {

    private static final Logger log = LoggerFactory.getLogger(SeatMapCache.class);

    private final StringRedisTemplate redis;
    private final BookingProperties props;

    SeatMapCache(StringRedisTemplate redis, BookingProperties props) {
        this.redis = redis;
        this.props = props;
    }

    /** @param loader reads the DB; may return null (nothing to show), which is not cached. */
    public String get(long showId, Supplier<String> loader) {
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
