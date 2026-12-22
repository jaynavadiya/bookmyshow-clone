# ADR 0004 — Seat holds: atomic conditional UPDATE in Postgres

- **Status:** Accepted
- **Date:** 2026-12-22

## Context

Reserved seating: users pick specific seats. During an on-sale, many users try to hold the
same seats within milliseconds. The naive "read status, then write HELD" has a race window
(both readers see AVAILABLE). We must never hold or sell one seat to two users.

## Options considered

| Option | Verdict |
|---|---|
| A. Pessimistic lock (`SELECT ... FOR UPDATE`, then update) | Correct, but holds row locks + DB connections while Java runs; queues pile up on hot seats; deadlock risk unless locked in sorted order |
| B. Optimistic lock (`@Version`, retry on conflict) | Great when conflicts are rare; under flash-sale contention causes retry storms |
| **C. Single atomic conditional `UPDATE ... WHERE status = 'AVAILABLE'`** | **Chosen** |
| D. Redis `SET NX EX` / Lua locks | Fastest, but a second source of truth; holds can be lost on crash/failover, so the DB must still guard correctness |

## Decision

Hold seats with one statement, inside one transaction:

```sql
UPDATE show_seat
SET    status = 'HELD', hold_id = :holdId, held_until = now() + :ttl
WHERE  show_id = :showId
  AND  seat_id IN (:seatIds)
  AND  (status = 'AVAILABLE' OR (status = 'HELD' AND held_until < now()))
```

If `updatedRows != seatIds.size()` → roll back the whole transaction → `409 Conflict`
(all-or-nothing). Seat IDs are sorted before the statement to keep lock order consistent.

**Why it is safe under READ COMMITTED:** the UPDATE locks each row as it modifies it. A
concurrent UPDATE on the same row blocks, and after the first commits Postgres re-evaluates
the WHERE clause against the new row version (it now sees `HELD`), so it matches nothing.
There is no read-then-write gap.

**Defence in depth:** booking confirmation (`HELD → BOOKED`) is also a conditional update
that requires `hold_id = :holdId AND status = 'HELD'`.

**Expiry:** lazy (the `held_until < now()` predicate makes a stale hold available
immediately) plus a scheduled sweeper that resets expired holds to `AVAILABLE` and fails
their pending bookings, so state and events stay tidy.

**Hold TTL:** 10 minutes, configurable (`bms.booking.hold-ttl`); load tests use ~30 s.

## Role of Redis

Redis is used where losing data is an inconvenience, never where it would cause an oversell:
seat-map/availability cache for browsing (seconds of staleness acceptable), gateway rate
limiting, later waiting-room tokens. A Redis-Lua hold implementation may be built in Phase 2
purely as a load-test comparison.

## Consequences

- Postgres remains the single source of truth for seat state.
- Throughput ceiling is the primary's write capacity on hot rows. Phase 2 load tests measure it.
- General-admission (counter-based) inventory is out of scope; it has a different hot-row
  problem (future ADR).

## Implementation notes (Phase 1)
- The hold UPDATE ends with `RETURNING seat_id, price, held_until`: one round trip gives the
  amount and the expiry (taken from the DB clock, so booking and seats agree exactly).
- The booking id is used as the `hold_id` on `show_seat`: one id traces a hold end to end.
- Confirm deliberately has no `held_until` check: a late payment may still confirm if nobody
  re-held the seats; if someone did, `hold_id` no longer matches → booking cancelled `SEATS_LOST`.
- Sweeper: one transaction per batch of ≤500 expired bookings locked with `SKIP LOCKED`.
- Lock order relies on the PK index scan; if load tests show deadlocks (SQLSTATE 40P01),
  switch to an explicit `SELECT ... ORDER BY seat_id FOR UPDATE` subquery.
