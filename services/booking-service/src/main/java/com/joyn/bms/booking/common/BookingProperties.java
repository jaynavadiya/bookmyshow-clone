package com.joyn.bms.booking.common;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** Tunables under {@code bms.booking.*}. (The sweeper interval is read directly by its @Scheduled.) */
@ConfigurationProperties("bms.booking")
public record BookingProperties(
        @DefaultValue("10m") Duration holdTtl,
        @DefaultValue("2s") Duration seatmapCacheTtl,
        @DefaultValue("1s") Duration seatmapLocalCacheTtl,
        @DefaultValue("postgres") HoldStrategy holdStrategy) {

    /** Which SeatClaimGate sits in front of the Postgres hold; spelled postgres / redis-lua in config. */
    public enum HoldStrategy { POSTGRES, REDIS_LUA }
}
