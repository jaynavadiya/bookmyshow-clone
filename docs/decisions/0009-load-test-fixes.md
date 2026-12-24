# ADR 0009 — Payment parallelism and two-level seat-map cache

- **Status:** Accepted
- **Date:** 2026-12-24

Both decisions fix bottlenecks measured in [`load-test-results.md`](../load-test-results.md).

## 1. `booking.booking-events` has 24 partitions, payment-service uses 24 threads
In Kafka, one partition is read by at most one thread of a consumer group, so partitions cap parallelism. Each
charge blocks its thread ~100 ms: 6 threads ≈ 52 payments/s measured, 24 allow about four times that.

- Set with `bms.payment.consumer-threads`; the partition count is `Topics.BOOKING_EVENTS_PARTITIONS` (also used by the DLT, which must match).
- **Rejected: handing records to a thread pool inside the consumer.** More parallelism per partition, but we would
  have to preserve order per booking and track offsets ourselves.
- **Caution:** adding partitions changes which partition a key maps to. A booking's `Requested` and `Cancelled` could
  then sit on different partitions and be processed out of order (ADR 0007 relies on that order). Only change the count
  once the topic is fully consumed. Existing topics are enlarged automatically at service startup.
- **Trade-off:** payments now run *during* the spike, competing with seat holds for the database.

## 2. Seat map: in-memory cache (1 s) in front of Redis (2 s)
Extends ADR 0006. Each instance keeps the finished bytes in a small Caffeine cache. When it expires, one request loads
it and the others wait for that result ("single flight"), so an expiry causes one query instead of hundreds.

- **Trade-off:** worst-case staleness grows from ~2 s to ~3 s, and two instances can briefly show different maps.
  Harmless, because the hold is always checked against Postgres.
- **Memory:** at most 50 shows × ~470 KB ≈ 24 MB per instance.
- **Rejected: only adding single flight to Redis.** Every request would still copy 470 KB out of Redis.
- **Later:** gzip the cached bytes; the response is repetitive JSON.
