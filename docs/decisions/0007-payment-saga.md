# ADR 0007 — Payment flow as a choreographed saga

- **Status:** Accepted
- **Date:** 2026-12-22

## Context
A booking spans two services (booking holds seats, payment charges money). A distributed
transaction (2PC) across them is slow, fragile, and unsupported by Kafka. We need every booking
to end in a consistent state: confirmed and paid, or cancelled and not charged (or refunded).

## Decision: choreographed saga (services react to each other's events; no central orchestrator)

```mermaid
sequenceDiagram
    participant B as booking-service
    participant K as Kafka
    participant P as payment-service
    B->>K: BookingRequested (outbox)
    K->>P: BookingRequested
    P->>P: mock gateway call (outside DB tx)
    P->>K: PaymentSucceeded | PaymentFailed (outbox)
    K->>B: result
    alt PaymentSucceeded and seats still ours
        B->>K: BookingConfirmed
    else PaymentFailed / seats lost / hold expired
        B->>K: BookingCancelled (compensation: seats released)
        K->>P: BookingCancelled
        P->>K: PaymentRefunded (only if it had charged)
    end
```

- **Payment idempotency:** `UNIQUE(booking_id)` + `INSERT ... ON CONFLICT DO NOTHING`: a
  redelivered BookingRequested can never charge twice.
- **Refund ordering is safe:** BookingRequested and BookingCancelled share key `bookingId`, so
  they sit on the same partition and payment-service always processes them in order.
- **Confirm without rollbacks:** booking-service locks the booking row, then the held seat rows
  (`SELECT ... FOR UPDATE`), compares counts and then either confirms or cancels `SEATS_LOST`, using
  plain writes only. Dedupe (`processed_event`) and the state change commit in one transaction.
  Savepoints were tried and rejected (Boot's JPA transaction manager disallows nesting by default;
  the JPA dialect doesn't support savepoints reliably). Lock order booking → seats matches cancel
  and the sweeper, so no deadlocks.
- **Demo simplification:** payment auto-charges on BookingRequested. A real flow would wait for
  the client to submit payment details (and hold TTL would cover that time).

**Rejected:** orchestration (a central saga coordinator; clearer for long flows, overkill for two
steps); 2PC/XA (blocking, not supported by Kafka).

## Consequences
- Bookings are eventually consistent: clients poll `GET /api/bookings/{id}` until CONFIRMED/CANCELLED.
- Every cancel reason (`PAYMENT_FAILED`, `HOLD_EXPIRED`, `SEATS_LOST`) flows through one
  BookingCancelled event; payment decides whether a refund is needed.
