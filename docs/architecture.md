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
Elasticsearch; Kibana is where we search them. A single `traceId` follows one booking
across the gateway, booking, Kafka, and payment.

## 3. Components

| Component | Owns | Responsibility | Status |
|---|---|---|---|
| api-gateway | nothing | Single entry point, routing, per-user rate limiting (Redis-backed) | 🚧 routing done |
| catalog-service | `catalog` schema | Events, venues, screens/sections, shows, seat layout. Read-heavy, cached. | 🚧 skeleton |
| booking-service | `booking` schema | Seat inventory per show, holds with TTL, booking lifecycle, outbox | 🚧 skeleton |
| payment-service | `payment` schema | Mock payment gateway with configurable latency/failure rate; idempotent on bookingId | 🚧 skeleton |
| libs/event-contracts | — | Versioned event payloads shared by producers/consumers | 📐 |
| libs/observability | — | JSON logging + tracing defaults applied to every service | 📐 |

**Why seat *inventory* lives in booking-service, not catalog:** the seat's status
(AVAILABLE/HELD/BOOKED) is the contended data. Keeping it in the same service and the
same database transaction as bookings means "hold seat + create booking" is one local ACID
transaction. Catalog owns the static layout ("row A has seats 1–20"); booking owns
the per-show live state.

## 4. Core flow: booking a seat

```mermaid
sequenceDiagram
    autonumber
    actor U as User
    participant G as api-gateway
    participant B as booking-service
    participant DB as Postgres (booking)
    participant K as Kafka
    participant P as payment-service

    U->>G: POST /bookings {showId, seatIds} + Idempotency-Key
    G->>B: forward (rate-limited)
    B->>DB: TX: conditionally mark seats HELD (only if AVAILABLE)<br/>+ insert booking PENDING + insert outbox row
    alt any seat not available
        B-->>U: 409 Conflict (seats taken)
    else all seats held
        B-->>U: 202 Accepted {bookingId, holdExpiresAt}
        B->>K: outbox relay publishes BookingRequested
        K->>P: BookingRequested
        P->>P: charge (mock; may fail / be slow)
        P->>K: PaymentSucceeded | PaymentFailed
        K->>B: result
        B->>DB: TX: seats BOOKED + booking CONFIRMED<br/>or seats AVAILABLE + booking FAILED
    end
    Note over B,DB: Scheduled sweeper releases holds past holdExpiresAt
```

This is a **saga** (choreographed): no distributed transaction; each step is a local
transaction plus an event, and failure triggers a compensating step (release seats).

## 5. Seat state machine (per show)

```mermaid
stateDiagram-v2
    [*] --> AVAILABLE
    AVAILABLE --> HELD: hold (atomic conditional update)
    HELD --> BOOKED: payment succeeded
    HELD --> AVAILABLE: payment failed / hold expired
    BOOKED --> [*]
```

The concurrency strategy for `AVAILABLE → HELD` (DB conditional update vs. row lock vs.
Redis lock) gets its own ADR in Phase 1, and the load test will compare them.

## 6. Data ownership

One Postgres instance, **one schema and one DB user per service** (see ADR 0002). A
service may only connect with its own credentials. This keeps the "database per service"
boundary real while fitting in 8 GB of RAM, and lets us split into separate instances later
by changing only connection config.

## 7. Deployment views

- **Local dev (Phase 0–3):** Docker Compose runs Postgres, Redis, Kafka, ELK; services run
  from the IDE or as containers.
- **Kubernetes (Phase 4):** `kind` cluster. Each service = Deployment + Service +
  ConfigMap/Secret + probes + resource limits. Infra stays single-replica locally.
  Manifests follow OpenShift rules (non-root, arbitrary UID) so they port to OpenShift.
