package com.joyn.bms.booking.inventory;

import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Claims seats in Redis with Lua scripts (a script runs atomically, so check-then-set has no race).
 * Any Redis failure lets the request through: Postgres still guards correctness.
 */
@Component
@ConditionalOnProperty(name = "bms.booking.hold-strategy", havingValue = "redis-lua")
class RedisSeatClaimGate implements SeatClaimGate {

    private static final Logger log = LoggerFactory.getLogger(RedisSeatClaimGate.class);

    @SuppressWarnings("rawtypes") // a script's result type is given as a Class, so List cannot be parameterised
    private final DefaultRedisScript<List> claim = script("redis/claim-seats.lua", List.class);
    private final DefaultRedisScript<Long> release = script("redis/release-seats.lua", Long.class);

    private final StringRedisTemplate redis;

    RedisSeatClaimGate(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public List<Long> tryClaim(long showId, String owner, List<Long> seatIds, Duration ttl) {
        try {
            List<?> taken = redis.execute(claim, keys(showId, seatIds), owner, Long.toString(ttl.toMillis()));
            // The script answers with 1-based positions in the key list.
            return taken.stream().map(i -> seatIds.get(((Long) i).intValue() - 1)).toList();
        } catch (DataAccessException e) {
            log.warn("Seat claim failed, leaving the decision to the database: {}", e.toString());
            return List.of();
        }
    }

    @Override
    public void release(long showId, String owner, List<Long> seatIds) {
        try {
            redis.execute(release, keys(showId, seatIds), owner);
        } catch (DataAccessException e) {
            log.warn("Seat claim release failed, the claim will expire on its own: {}", e.toString());
        }
    }

    /**
     * The literal braces are a Redis Cluster hash tag: only the show id is hashed, so all of a
     * show's keys land in one slot, which a multi-key script requires.
     */
    private static List<String> keys(long showId, List<Long> seatIds) {
        return seatIds.stream().map(seatId -> "seatclaim:{" + showId + "}:" + seatId).toList();
    }

    private static <T> DefaultRedisScript<T> script(String path, Class<T> resultType) {
        DefaultRedisScript<T> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource(path));
        script.setResultType(resultType);
        return script;
    }
}
