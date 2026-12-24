package com.joyn.bms.gateway.logging;

import io.micrometer.tracing.handler.TracingObservationHandler.TracingContext;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.server.reactive.observation.ServerRequestObservationContext;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;
import reactor.core.publisher.Mono;

/**
 * One log line per request at the front door, and the trace id back to the client in X-Trace-Id,
 * so "my booking failed" can be answered by searching for the id the client saw.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class RequestLogFilter implements WebFilter {

    static final String TRACE_ID_HEADER = "X-Trace-Id";
    private static final Logger log = LoggerFactory.getLogger(RequestLogFilter.class);

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        String path = exchange.getRequest().getPath().value();
        if (path.startsWith("/actuator")) {
            return chain.filter(exchange); // health probes every few seconds would drown the real traffic
        }
        long start = System.nanoTime();
        // beforeCommit = just before the status line is sent. Unlike a callback on the chain, it also sees
        // the final status of errors, which Spring turns into a response outside all filters.
        exchange.getResponse().beforeCommit(() -> Mono.fromRunnable(() -> {
            String traceId = traceId(exchange);
            if (traceId != null) {
                exchange.getResponse().getHeaders().set(TRACE_ID_HEADER, traceId);
            }
            HttpStatusCode status = exchange.getResponse().getStatusCode();
            log.atInfo()
                    .addKeyValue("traceId", traceId)
                    .addKeyValue("httpMethod", exchange.getRequest().getMethod().name())
                    .addKeyValue("httpPath", path)
                    .addKeyValue("httpStatus", status == null ? 200 : status.value())
                    .addKeyValue("durationMs", Duration.ofNanos(System.nanoTime() - start).toMillis())
                    .log("Request handled");
        }));
        return chain.filter(exchange);
    }

    /**
     * Read from the request, not from the thread: a reactive request hops between threads, so the usual
     * per-thread context (MDC) is empty here. spring.reactor.context-propagation=auto would fill it, but it
     * does so on every reactive step and accounted for most of tracing's CPU cost in the gateway (ADR 0010).
     */
    private static String traceId(ServerWebExchange exchange) {
        return ServerRequestObservationContext.findCurrent(exchange.getAttributes())
                .map(context -> context.<TracingContext>get(TracingContext.class))
                .map(TracingContext::getSpan)
                .map(span -> span.context().traceId())
                .orElse(null);
    }
}
