# ADR 0006 — Booking API idempotency and seat-map caching

- **Status:** Accepted
- **Date:** 2026-12-22

## Idempotency

**Problem:** users double-click "Book", mobile networks retry, gateways retry on timeout. Each
retry must not create a second booking (or hold a second set of seats).

**Decision:**
- `POST /api/bookings` requires an `Idempotency-Key` header (client-generated, e.g. a UUID per
  checkout attempt) and `X-User-Id` (stand-in for authentication until auth is added).
- `UNIQUE(user_id, idempotency_key)` on `booking` is the real guard, not an in-memory check.
- Flow: look up the key → if found, replay the stored booking (200). Otherwise run the hold
  transaction. If it fails with a unique violation **or** a seat conflict, look the key up again:
  a concurrent request with the same key has won and committed, so replay its booking (200).
  Only if no booking exists is it a genuine `409 Conflict`.
- Replays do not compare request bodies (Stripe does; possible improvement → 422 on mismatch).

**Rejected:** idempotency keys in Redis only (lost on eviction/restart → duplicate bookings).

## Seat-map cache

**Problem:** during an on-sale, tens of thousands of users refresh the seat map. Serving each
from Postgres competes with the holds for the same rows and connections.

**Decision:** cache-aside in Redis, key `seatmap:{showId}`, **TTL-only (2 s), no eviction on
writes**. If Redis is unavailable, fall back to Postgres (short timeouts so it fails fast).

**Why not evict on every hold?** In a spike every hold would evict the key, the hit rate would
collapse to ~0, and the cache would protect nothing. Staleness is harmless because the map is
only advisory: every hold is validated against Postgres (ADR 0004), so a stale "available" seat
just yields a 409.

**Consequence:** users can see a seat as available for up to 2 s after it was taken.

**Update (ADR 0009):** load tests showed Redis alone was not enough. An in-memory cache (1 s) now sits in
front of it; staleness is up to ~3 s.
