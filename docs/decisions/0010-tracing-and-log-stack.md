# ADR 0010 — Tracing through the outbox, and an opt-in log stack

- **Status:** Accepted
- **Date:** 2026-12-24

## Context
One booking crosses three services and Kafka twice. We want to find all of its log lines with one search, on a machine with
8 GB of RAM where Docker has 3.8 GB.

## 1. The outbox row stores the trace context
Micrometer Tracing (OpenTelemetry underneath) carries the trace over HTTP and into Kafka consumers by itself. It cannot cross our
outbox: the relay publishes later, on another thread. So `OutboxWriter` saves the W3C `traceparent` in a nullable column and
`OutboxRelay` sends it as the record's header.

- **Rejected: putting the trace id in `EventEnvelope`.** It is transport metadata, not part of the business event, and consumers
  would need their own code; the header is understood by any tracing library.
- **Rejected: turning on tracing for `KafkaTemplate`.** It would attach the relay's own trace, not the request's.
- **Rejected: Debezium** (publishing from the database log): solves this and polling, but is one more heavy component.
- **Trade-off:** the wait in the outbox is not visible as a step of its own.
- **Limit:** hold expiry runs in the sweeper's trace. Every state change also logs `bookingId`, which finds it.

## 2. Trace ids in logs only; no span storage
Nothing receives spans, so there is no timeline view. We depend on the tracing modules directly, not on
`spring-boot-starter-opentelemetry`, which would also try to push metrics to a collector we do not run. Jaeger can be added
later by adding an exporter; the instrumentation stays as it is.

## 3. Log lines
- State changes are logged after commit, with a fixed message plus fields (`bookingId`, `showId`, `reason`...).
- The gateway logs one line per request and returns `X-Trace-Id`. Health checks are not logged.
- A rejected hold (409) is visible in the gateway's line only; logging it again in booking-service would double the volume in a sale.

## 4. Elasticsearch + Kibana + Filebeat, opt-in
Compose profile `observability`; nothing starts by default, and no service depends on it.

| Container | Limit | Measured |
|---|---|---|
| Elasticsearch (heap 512 MB) | 1 GB | 875–1019 MiB (at its limit, mostly file cache) |
| Kibana | 1 GB | 810–890 MiB |
| Filebeat | 128 MB | 37–55 MiB |

- **Kibana needs a 768 MB heap:** 512 and 640 both crashed at startup on 9.5.9.
- **Rejected: Loki.** Lighter, but Elasticsearch is what we want to learn (ADR 0001).
- **Rejected: Logstash.** Our logs are already JSON, so there is nothing to transform.
- **Security is off**, so ports are bound to 127.0.0.1 only. Not acceptable outside a laptop.
- Filebeat reads files because services run on the host. In Kubernetes it will read container output instead.
- **Workaround:** Docker Desktop hides the growth of open Mac files from containers, so `load-tests/stack.sh` touches the logs every 2 s.
  Not needed in Kubernetes.

## 5. Keep tracing cheap
Automatic context propagation in the gateway is **off**: it caused most of tracing's CPU cost there. The request log reads the trace from the
request instead. Consequence: other gateway log lines written inside a reactive step (e.g. a rate limiter's Redis timeout) may
have no `traceId`. Baggage and B3 headers are off because we do not use them.

Remaining cost: roughly 10-15% CPU per request, no measurable throughput loss
([measurements](../load-test-results.md#tracing-and-logging-cost)).
