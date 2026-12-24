# Load test results (Phase 2)

Run on 2026-12-24. How to run them yourself: [`load-tests/README.md`](../load-tests/README.md).

## Summary

- **No seat was sold twice**: 0 in 77,226 bookings (68,209 confirmed) across 55 shows, including
  overloaded runs. Every finished flash-sale run also passed 8 consistency checks (seats, bookings, payments, refunds).
- **Payment backlog fixed:** saga p95 (seat held → confirmed or cancelled) fell from 22–23 s to 3–5 s at 800 req/s.
- **Seat-map crash fixed:** at 400 req/s browsing went from running out of memory to p95 6 ms.
- **Redis-Lua gate vs Postgres only, at overload:** 1.2–1.6x the throughput and about half the p95
  in 3 of 3 paired runs, with 0 rolled-back Postgres transactions instead of 4,000–8,000.

## Read this before quoting a number

Everything (k6, 4 JVMs, Postgres, Redis, Kafka, a desktop with a browser) shared one 8 GB, 8-core Mac
that was swapping. The same old build at 800 req/s gave a p95 of 599 ms in one run and 46 ms in another.
So:
- Trust differences that are large and repeat in every pair, and counts (rollbacks, violations).
- Do not quote absolute latencies as the system's capability, and do not read anything into small differences.
- Runs last 10–15 s. They show behaviour in a spike, not over hours.
- Holds lasted 30 s instead of the real 10 min, to exercise expiry.

## Flash sale: 800 req/s for 10 s on one 5,000-seat show

Each request is a new user trying to hold 1–4 adjacent seats; half of them want the best 10%.
Two runs each, in alternating order. "Phase 1" is the code before this phase.

| Build | Payment threads | HTTP p95 (run 1 / 2) | Saga p95 of confirmed (run 1 / 2) |
|---|---|---|---|
| Phase 1 | 6 | 599 / 46 ms | 22.1 / 23.2 s |
| Phase 2 | 6 | 332 / 36 ms | 23.3 / 23.3 s |
| Phase 2 | 24 | 145 / 472 ms | **3.1 / 5.3 s** |
| Phase 2 + redis-lua | 24 | 148 / 64 ms | **3.9 / 3.6 s** |

The saga improvement comes from the payment threads. HTTP latency shows no reliable difference.

## Postgres vs Redis-Lua: 2,000 req/s offered for 10 s (more than the machine can take)

| Pair | Strategy | Served | p95 all | p95 of 409s | p50 of 201s | Postgres rollbacks |
|---|---|---|---|---|---|---|
| 1 | postgres | 972/s | 1,119 ms | 1,138 ms | 262 ms | 8,227 |
| 1 | redis-lua | 1,173/s | 560 ms | 542 ms | 327 ms | 0 |
| 2 | postgres | 549/s | 1,914 ms | 1,988 ms | 388 ms | 4,220 |
| 2 | redis-lua | 780/s | 978 ms | 651 ms | 666 ms | 0 |
| 3 | postgres | 607/s | 1,555 ms | 1,643 ms | 389 ms | 4,831 |
| 3 | redis-lua | 983/s | 663 ms | 577 ms | 453 ms | 0 |

Rejections get much cheaper because they no longer open a transaction. The median winner is *slower*:
it pays for the extra Redis call and still does all the Postgres work. See ADR 0008.

## Payment failures: 300 req/s, 50% of payments declined

| Strategy | Confirmed | Cancelled | Saga p95 of cancelled |
|---|---|---|---|
| postgres | 787 | 760 | 8.1 s |
| redis-lua | 806 | 831 | 5.2 s |

All seats of declined bookings were released and all checks passed.

## Browsing: seat map of one show (~470 KB per response)

| Offered | Phase 1 | Phase 2 |
|---|---|---|
| 100 req/s | p95 43 ms | p95 109 ms (noise: the median fell from 6 to 2 ms) |
| 400 req/s | **54/s served, p95 13.3 s, OutOfMemoryError** | **400/s served, p95 6 ms** |

## What we found

1. **Payments could not keep up (fixed, ADR 0009).** Six threads, each blocked ~100 ms by the mock
   gateway, gave 52 payments/s. A sale fills the queue in seconds, so a payment waited up to 20 s and
   at 2,000 req/s two holds expired before being paid. Now 24 partitions and 24 threads.
2. **Seat-map stampede (fixed, ADR 0009).** Every request copied 470 KB from Redis into the heap. Redis reads
   timed out, all requests fell back to Postgres together, and the heap ran out.
3. **Missing index on `show_seat.hold_id` (fixed).** Confirm and release searched through all held seats;
   one lookup read 5,691 buffers to find nothing. Its effect was not measured separately.
4. **`booking-service` hung once at startup (mitigated, not proven fixed).** See below.
5. **The gateway's rate limiter fails open.** Its Redis calls time out after 200 ms; it then logs an error and lets the request through (14 times
   in one session). Reasonable (Redis trouble should not stop sales), but it means no
   rate limiting exactly when Redis is struggling.

### The startup hang

In one run, `booking-service` got a spike seconds after starting and never recovered: no HTTP, no Kafka, not
even a clean shutdown. The thread dump showed a deadlock:

- Virtual threads run on a few real "carrier" threads (8 here, one per core). A virtual thread that
  blocks while loading a class is *pinned*: it keeps its carrier.
- When run with `java -jar`, Spring Boot's own class loader reads classes from the nested jars under a lock.
- All 8 carriers were occupied by pinned threads, waiting for locks such as that one. The virtual thread
  holding the lock was ready to continue but had no carrier to run on.

**Mitigation:** `load-tests/stack.sh` runs the jar *extracted* (`-Djarmode=tools ... extract`), so the JDK's class
loader is used and that lock does not exist. This is also the layout Spring Boot recommends for containers.
**Not proven:** 14 cold starts into a spike with the packed jar and 14 with the extracted one all survived, so we
could not reproduce the hang and cannot show the fix prevents it.
**For Phase 4:** build images from the extracted layout, and warm the service up before readiness turns green.

## Tracing and logging cost

Phase 3 added tracing, a log line per gateway request and per booking step. The first version was clearly slower: at 800 req/s
offered it served 505 and 452 req/s, against 754 and 631 for the build before it.

The Mac was swapping (~7.5 GB), so latency was too noisy to find the cause. We measured **CPU time per request** instead, at 400 req/s,
which is below saturation. Averages, in CPU ms per request:

| Build | gateway | booking | payment |
|---|---|---|---|
| Before Phase 3 (5 runs) | 1.27 | 1.89 | 0.93 |
| First version (3 runs) | 2.00 | 2.53 | 1.18 |
| Final configuration (2 runs) | 1.45 | 2.03 | 1.09 |

- **Main cause:** `spring.reactor.context-propagation: auto` restores the trace on every reactive step in the gateway, only so that
  one log line could read it. The filter now reads it from the request (`RequestLogFilter`).
- Also off: baggage and B3 headers, which we do not use. Their separate effect was too small to prove.
- **Remaining cost:** roughly 10-15% more CPU per request. Noise between identical runs was up to about 20%, so treat it as an estimate.
- **Back at 800 req/s** (new, before, before, new): 612, 450, 538, 445 req/s served. No measurable difference.
- Invariants held in every run. These absolute numbers are lower than those above because the machine was swapping more.
