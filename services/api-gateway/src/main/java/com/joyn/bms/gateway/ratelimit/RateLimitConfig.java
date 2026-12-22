package com.joyn.bms.gateway.ratelimit;

import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Mono;

@Configuration(proxyBeanMethods = false)
class RateLimitConfig {

    /**
     * Who a request counts against. Per-user buckets mean one hammering client cannot starve the
     * others, and during an on-sale they shield booking-service (and its hot seat rows) from bots.
     * X-User-Id stands in for authentication; anonymous callers share a bucket per IP.
     */
    @Bean
    KeyResolver userKeyResolver() {
        return exchange -> {
            String user = exchange.getRequest().getHeaders().getFirst("X-User-Id");
            if (user != null && !user.isBlank()) {
                return Mono.just("user:" + user);
            }
            var address = exchange.getRequest().getRemoteAddress();
            return Mono.just("ip:" + (address == null ? "unknown" : address.getAddress().getHostAddress()));
        };
    }
}
