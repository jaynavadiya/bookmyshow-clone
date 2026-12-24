# Architecture

> Living document. Update when components, flows, or data ownership change.
> Status markers: ✅ built · 🚧 in progress · 📐 designed, not built.

## 1. The problem we are solving

A popular show goes on sale. ~50,000 users arrive within seconds for ~5,000 seats.

- **Load** (many requests) is the easy half: stateless services scale horizontally.
- **Contention** (many requests for the *same* rows) is the hard half. The system must:
  1. never sell one seat to two people,
  2. hold seats for a user for a limited time while they pay, then release them automatically,
  3. survive retries and double-clicks without double-charging (idempotency),
  4. keep the database and the message bus consistent (no "booked but no event sent"),
  5. degrade gracefully instead of falling over (rate limiting; later, a waiting room).

## 2. System overview

```mermaid
flowchart LR
    client([k6 / API client]) --> gw[api-gateway<br/>routing, rate limiting]
    gw --> cat[catalog-service<br/>events, venues, shows, seat maps]
    gw --> book[booking-service<br/>holds, bookings]
    book <--> redis[(Redis<br/>cache, rate limits)]
    cat <--> redis
    cat --> pgc[(Postgres<br/>schema: catalog)]
    book --> pgb[(Postgres<br/>schema: booking)]
    pay[payment-service<br/>mock gateway] --> pgp[(Postgres<br/>schema: payment)]
    book -- BookingRequested --> kafka{{Kafka}}
    kafka -- BookingRequested --> pay
    pay -- PaymentSucceeded / PaymentFailed --> kafka
    kafka -- payment results --> book

    subgraph observability
      fb[Filebeat] --> es[(Elasticsearch)] --> kib[Kibana]
    end
```

All services write JSON logs to stdout with `traceId`/`spanId`; Filebeat ships them to
Elasticsearch; Kibana is where we search them (ADR 0010). One `traceId` follows a booking across the
gateway, booking, Kafka and payment, and the client gets it back as `X-Trace-Id`. The log stack is optional:
no service depends on it.

The trace crosses the outbox because `outbox_event.traceparent` stores the request's trace context and the
relay sends it as the Kafka record's `traceparent` header. A hold that expires is cancelled by the sweeper in a
separate trace; `bookingId` finds both.

## 3. Components

| Component | Owns | Responsibility | Status |
|---|---|---|---|
| api-gateway | nothing | Single entry point, routing, per-user rate limiting on `POST /api/bookings` (Redis token bucket, 429 when exceeded), one log line per request, `X-Trace-Id` response header | ✅ |
| catalog-service | `catalog` schema | Events, venues, sections, seats, shows, prices; publishes ShowScheduled | ✅ (caching later) |
| booking-service | `booking` schema | Seat inventory per show, holds with TTL (ADR 0004), idempotent booking API, confirm/cancel, expiry sweeper, two-level seat-map cache: in-memory then Redis (ADR 0006, 0009), optional Redis-Lua claim gate (ADR 0008) | ✅ |
| payment-service | `payment` schema | Mock payment gateway (configurable latency/failure rate), idempotent by bookingId, refunds on BookingCancelled (ADR 0007) | ✅ |
| libs/event-contracts | — | `EventEnvelope`, topic/event-type constants, versioned payload records | ✅ |
| libs/messaging | outbox + processed_event tables (in each using service's schema) | Transactional outbox writer + relay (carries the trace context), idempotent-consumer helper, Kafka error handler; Spring Boot auto-configuration, ships its own Liquibase changelog | ✅ |

**Why seat *inventory* lives in booking-service, not catalog:** the seat's status
(AVAILABLE/HELD/BOOKED) is the contended data. Keeping it in the same service and the
same database transaction as bookings means "hold seat + create booking" is one local ACID
transaction. Catalog owns the static layout ("row A has seats 1–20"); booking owns
the per-show live state.

## 4. Show scheduling: how inventory gets created ✅

```mermaid
sequenceDiagram
    autonumber
    actor A as Admin
    participant C as catalog-service
    participant CDB as Postgres (catalog)
    participant K as Kafka
    participant B as booking-service
    participant BDB as Postgres (booking)

    A->>C: POST /api/catalog/shows
    C->>CDB: TX: insert show + prices + outbox_event(ShowScheduled)
    C-->>A: 201 Created
    loop every 200 ms
        C->>CDB: SELECT unpublished outbox rows FOR UPDATE SKIP LOCKED
        C->>K: publish to catalog.show-events (key = showId), wait for ack
        C->>CDB: mark published
    end
    K->>B: ShowScheduled
    B->>C: GET /api/catalog/shows/{id}/seats (outside any DB transaction)
    B->>BDB: TX: insert processed_event (skip if duplicate) + 5,000 show_seat rows
```

## 5. Core flow: booking a seat

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant G as api-gateway
    participant B as booking-service
    participant DB as Postgres (booking)
    participant K as Kafka
    participant P as payment-service

    U->>G: POST /api/bookings {showId, seatIds}<br/>headers: X-User-Id, Idempotency-Key
    G->>B: forward (rate-limited)
    B->>DB: TX: conditionally mark seats HELD (only if AVAILABLE)<br/>+ insert booking PENDING + insert outbox row
    alt any seat not available
        B-->>U: 409 Conflict (seats taken)
    else all seats held
        B-->>U: 201 Created {bookingId, holdExpiresAt}, status PENDING
        B->>K: outbox relay publishes BookingRequested
        K->>P: BookingRequested
        P->>P: charge (mock, may fail or be slow)
        P->>K: PaymentSucceeded | PaymentFailed
        K->>B: result
        B->>DB: TX: seats BOOKED + booking CONFIRMED<br/>or seats AVAILABLE + booking CANCELLED
    end
    Note over B,DB: Scheduled sweeper releases holds past holdExpiresAt
```

Refunds and every edge case (expiry, seats lost) are in ADR 0007. This is a **saga** (choreographed): no distributed transaction; each step is a local
transaction plus an event, and failure triggers a compensating step (release seats).

## 6. Seat state machine (per show)

```mermaid
stateDiagram-v2
    [*] --> AVAILABLE
    AVAILABLE --> HELD: hold (atomic conditional update)
    HELD --> BOOKED: payment succeeded
    HELD --> AVAILABLE: payment failed / hold expired
    BOOKED --> [*]
```

`AVAILABLE → HELD` is a conditional UPDATE in Postgres (ADR 0004). With
`bms.booking.hold-strategy=redis-lua`, a Redis script first turns away users whose seats are already
claimed, so they never reach Postgres (ADR 0008). Postgres decides in both cases.
Comparison: [`load-test-results.md`](load-test-results.md).

## 7. Data ownership

One Postgres instance, **one schema and one DB user per service** (see ADR 0002). A
service may only connect with its own credentials. This keeps the "database per service"
boundary real while fitting in 8 GB of RAM, and lets us split into separate instances later
by changing only connection config.

## 8. Deployment views

- **Local dev (Phase 0–3):** Docker Compose runs Postgres, Redis, Kafka, ELK; services run
  from the IDE or as containers.
- **Kubernetes (Phase 4) ✅:** `deploy/k8s/`, one `kind` node (ADR 0011). Each service = Deployment + Service + probes + requests/limits, with
  a shared ConfigMap and one Secret per database user. Postgres and Kafka are StatefulSets, Redis a Deployment without a disk; one copy each.
  The gateway is the only door (`localhost:8088`); on a real cluster that would be an Ingress or an OpenShift Route. The log stack does not
  fit beside it, so logs are read with `kubectl logs`. Pods run non-root with a read-only file system, so they port to OpenShift.
- **When a booking pod dies:** the gateway retries on another pod (safe thanks to the Idempotency-Key), Kafka hands its partitions to the
  survivor after 10 s, and Kubernetes restarts it. Real example: [`kubernetes-logs.md`](kubernetes-logs.md).
