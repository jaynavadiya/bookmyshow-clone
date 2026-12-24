# 04 — Observability: logs, traces and following one booking

Code: `libs/messaging` (`TraceContexts`, `OutboxWriter`, `OutboxRelay`), `RequestLogFilter`, `deploy/compose/observability/`.
Decision: ADR 0010.

## 1. The problem
One booking passes through the gateway, booking-service, Kafka, payment-service, Kafka and booking-service again. When a
user says "my booking failed", its log lines are spread over three services, mixed with thousands of others.
We need one id that is on all of them, and one place to search.

Observability is usually split into three signals:
- **Logs:** what happened, line by line.
- **Traces:** which steps belong to one request, and how long each took.
- **Metrics:** numbers over time (requests/s, memory). Cheap to keep, but cannot tell you about *one* booking.

We have logs with trace ids. Metrics and a timeline view of traces are not built yet.

## 2. Trace, span and `traceparent`
- A **trace** is the whole journey. It has a 32-character `traceId`.
- A **span** is one step of it (one HTTP call, one Kafka message handled), with its own `spanId`.
- To continue a trace in another service, the caller sends a standard header:

```
traceparent: 00-0af7651916cd43dd8448eb211c80319c-b7ad6b7169203331-01
             version  traceId                    parent span id   flags (01 = sampled)
```

**Micrometer Tracing** is Spring's API for this, like SLF4J is for logging. **OpenTelemetry** is the implementation behind it.
Boot creates a span for every HTTP request, reads and sends `traceparent`, and puts the ids in the log context.

## 3. How the id gets into every log line: MDC
The **MDC** (mapped diagnostic context) is a small map attached to the current *thread*. Whatever is in it is added to each
log line that thread writes. That explains when it breaks: **as soon as work moves to another thread.**

| Where the work moves | What carries the trace across |
|---|---|
| Another service over HTTP | the `traceparent` header, sent automatically |
| Reactive code in the gateway, which hops threads constantly | our filter reads it from the request; the automatic option was too slow (section 8) |
| Kafka consumer | the record's header, read because `listener.observation-enabled: true` |
| **Our outbox relay** | nothing automatic: we had to build it |

## 4. The outbox gap
The request writes a row to `outbox_event` and finishes. Up to 200 ms later a scheduled job, on another thread, sends it to Kafka.
That job has no idea which request wrote the row. It even has a trace of its own, so automatic tracing would attach *that* one:
a trace id in every line, but the wrong one.

The fix follows the outbox idea itself: **if it must survive until later, store it with the row.** `OutboxWriter` saves the current
`traceparent` in a column, and `OutboxRelay` copies it into the Kafka record's header. The consumer needs no change.

The same applies to any "do it later" design: job tables, delayed queues, batch jobs.

**Known limit:** when a hold expires, the *sweeper* cancels the booking, in its own trace. Search by `bookingId` to see that part.
So use `traceId` for "what did this request cause" and `bookingId` for "everything about this booking".

## 5. Structured logging
`"Booking 3f0c held for show 7"` is easy to read but hard to search. We log a fixed message plus fields:

```java
log.atInfo().addKeyValue("bookingId", id).addKeyValue("showId", showId).log("Booking held");
```

The output is one JSON object per line, in **ECS** (Elastic Common Schema, agreed field names). Now "how many bookings were
cancelled, by reason" is a query, not a regular expression.

We log state changes **after the commit**. A line written inside the transaction would claim something happened even if it rolled back.

## 6. Elasticsearch, Kibana, Filebeat from zero
- **Filebeat** follows the log files, remembers how far it has read, and sends new lines on.
- **Elasticsearch** stores each line as a JSON *document* in an *index* (roughly a table). Its strength is the **inverted index**: for
  every value it keeps the list of documents containing it, like the index at the back of a book, so searches do not scan everything.
- **Kibana** is the web UI: search, charts, dashboards.

Two field types matter: **`text`** is split into words for full-text search (`message`), **`keyword`** is kept whole for exact
matching and grouping (`traceId`, `bookingId`). Choosing wrongly is the classic beginner's mistake. Our
`index-template.json` sets the types so Elasticsearch does not have to guess.

Services write to **stdout** and know nothing about Elasticsearch. If it is down, bookings carry on and only searching stops.
In Kubernetes the platform collects stdout, so no code changes in Phase 4.

## 7. Try it
See "Log stack" in `deploy/compose/README.md`: start it, run `scripts/demo-flow.sh`, and paste the trace id it prints into Kibana.

## 8. Observability is not free
Our first version cut throughput by about 30%. The culprit was one line, `spring.reactor.context-propagation: auto`, which copies the
trace into the current thread at *every* reactive step. We only needed it in one place, so we now read it there directly.

How it was found: latency on a swapping laptop is mostly noise, so we compared **CPU time per request** below saturation and switched
off one suspect at a time. Numbers: `docs/load-test-results.md`.

## Interview questions
1. *How do you debug one failed request across services?* The client gets `X-Trace-Id`; search it in Kibana, sorted by time.
2. *How does a trace cross Kafka?* As a record header, just like HTTP. The producer writes it and the consumer continues it.
3. *Does tracing work with a transactional outbox?* Not by itself: the relay is another thread, later. Store the trace context in the row.
4. *Why did your traceId disappear in async code?* MDC is tied to a thread; the context must be handed over explicitly.
5. *Logs, metrics or traces?* Metrics tell you something is wrong, traces show where, logs say why.
6. *What is sampling?* Keeping the full timing data of only some traces to save cost. Our trace ids are in the logs either way.
7. *Why not send logs from the app straight to Elasticsearch?* Then a slow Elasticsearch could slow down or break bookings.
8. *What does tracing cost?* We measured roughly 10-15% CPU per request after tuning; the first version was far worse.
9. *What must never be logged?* Passwords, tokens, card data. We log ids only.
