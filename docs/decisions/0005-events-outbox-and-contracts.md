# ADR 0005 — Events: envelope, transactional outbox, idempotent consumers

- **Status:** Accepted
- **Date:** 2026-12-22

## Context

Services communicate asynchronously via Kafka. Two classic failure modes:
1. **Dual write:** a service commits to its DB and then publishes to Kafka. If it crashes in
   between (or Kafka is down), the DB and the rest of the system disagree forever.
2. **Duplicate delivery:** Kafka is at-least-once; a consumer may see the same event twice.

## Decisions

### Envelope (JSON, shared via `libs/event-contracts`)
```json
{ "eventId": "uuid", "eventType": "BookingRequested", "version": 1,
  "occurredAt": "2026-12-22T10:00:00Z", "aggregateId": "<bookingId>", "payload": { ... } }
```
- Payloads are Java records in `libs/event-contracts`, one per event + version
  (e.g. `BookingRequestedV1`). Evolve by adding fields; breaking change = new version.
- Serialized as JSON strings with our own `ObjectMapper` (Kafka sees `String` key/value).
  Explicit and framework-version-proof; no type headers coupling producers to consumer classes.

### Topics (one per producing service; key = aggregate id)
| Topic | Producer | Key | Events |
|---|---|---|---|
| `catalog.show-events` | catalog | showId | `ShowScheduled` |
| `booking.booking-events` | booking | bookingId | `BookingRequested`, `BookingConfirmed`, `BookingCancelled` |
| `payment.payment-events` | payment | bookingId | `PaymentSucceeded`, `PaymentFailed`, `PaymentRefunded` |

Same key → same partition → per-aggregate ordering.

### Transactional outbox (`libs/messaging`)
- Business change + insert into `outbox_event` happen in **one local DB transaction**.
- A relay (scheduled, every ~200 ms) reads unpublished rows with
  `FOR UPDATE SKIP LOCKED` (safe with multiple instances), sends them to Kafka, waits for the
  broker ack, then sets `published_at`.
- Result: at-least-once publishing; an event is never lost and never sent for a rolled-back change.
- The library ships its Liquibase changelog; each service includes it into its own schema.

### Idempotent consumers
- Each consuming service has a `processed_event(event_id PK)` table. Handling an event and
  inserting its id happen in one transaction; a duplicate hits the PK and is skipped.
- Business operations are also naturally idempotent where possible (e.g. payment keyed by bookingId).

### Show inventory: event notification + callback
`ShowScheduled` carries ids only (showId, venueId, startsAt). booking-service then calls
catalog's REST API for the seat list and creates `show_seat` rows.
**Why not put every seat in the event?** A stadium has 50k+ seats; payloads would approach
Kafka's default 1 MB message limit. **Trade-off:** booking depends on catalog being up when it
processes the event. Acceptable: if the call fails, the consumer retries (event stays unacked).

## Consequences
- **Failed events → dead-letter topics (fixed in Phase 1C).** Originally the error handler logged
  and *skipped* after retries (observed in dev: a show left without inventory). Now: exponential
  backoff (500 ms ×2, max 5 s, ~6 attempts, ~20 s), then publish to `<topic>.DLT` on the same
  partition number; malformed JSON goes to the DLT immediately. Trade-off: while a record retries,
  its partition is blocked. DLT topics are declared explicitly with the same partition count as the
  source (an auto-created 1-partition DLT can't receive records from partitions 1–5). Spring Kafka 4
  defaults to a `-dlt` suffix, so we pass our own resolver. **Still missing:** DLT replay tooling.
- **Every topic is declared explicitly** (`NewTopic`, 6 partitions; `booking.booking-events` and its DLT have 24, ADR 0009). A topic auto-created by the
  broker gets 1 partition, which silently caps consumer parallelism at 1.
- Events can arrive more than once and slightly delayed; every consumer must tolerate both.
- Outbox table must be cleaned periodically (published rows older than N days); added later.
