# ADR 0008 — Optional Redis-Lua claim gate in front of the seat hold

- **Status:** Accepted (optional; the default stays `postgres`)
- **Date:** 2026-12-24

## Context
ADR 0004 holds seats with a conditional UPDATE in Postgres. It is correct, but in an on-sale most requests lose,
and every loser still opens a transaction, may wait on a row lock, rolls back, and runs two more queries.

## Decision
`bms.booking.hold-strategy=redis-lua` puts a gate in front. A Lua script claims all requested seats in Redis, or none:
- **Claim refused:** 409 at once, without a Postgres transaction.
- **Claim granted:** the ADR 0004 UPDATE still runs and still decides. **Redis can only say "no" early; it can never sell a seat.**

| Situation | What happens |
|---|---|
| Redis down or slow | Requests go straight to Postgres (fail open) |
| Redis loses its data | Same: Postgres still rejects a taken seat |
| Booking cancelled | Claim deleted after the DB commit, and only if this request still owns it |
| Booking confirmed | Claim expires by itself; Postgres says BOOKED from then on |
| Crash between claim and commit | Seats look taken until the claim's TTL ends (same as the hold TTL) |

**The claim's owner is `userId:idempotencyKey`, not the booking id.** Otherwise a double-click would get a 409 from
its own first request instead of the same booking.

## Alternatives rejected
- **Redis as the only source of truth for holds:** faster for winners too, but a Redis restart could sell a seat
  twice, and hold + booking + outbox would no longer be one transaction.
- **`SET NX` per seat without Lua:** not all-or-nothing; two users wanting overlapping seats could each get half.

## Result
At overload: 1.2–1.6x throughput, about half the p95, no rollbacks. At 800 req/s: no reliable difference.
Median winners are a little slower. Numbers in [`load-test-results.md`](../load-test-results.md).

**Why not the default:** it only helps past the point where Postgres is saturated, and it adds a second place where a
seat can look taken. Turn it on for big on-sales.

## Consequences
- After-commit releases run one booking at a time, each waiting up to 200 ms if Redis is down, so a large expiry batch would be slow.
- Redis runs with `allkeys-lru`: claims can be evicted under memory pressure. Safe, just less effective.
