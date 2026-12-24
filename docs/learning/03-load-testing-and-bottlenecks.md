# 03 — Load testing and finding bottlenecks

Code: `load-tests/`, `SeatMapCache`, `RedisSeatClaimGate`, `BookingEventsListener`. Results: `docs/load-test-results.md`.

## 1. Percentiles, not averages
If 99 requests take 10 ms and one takes 5 s, the average is 60 ms, which describes nobody. **p95 = 400 ms** means 95% of
requests were at least that fast. We report winners (201) and losers (409) separately: most requests are
losers, so a combined number would hide how winners fare.

## 2. Open vs closed load
- **Closed:** 100 users in a loop, each waiting for a response before sending again. If the server slows down, so
  does the load. The test goes easy on the server just when it struggles (*coordinated omission*).
- **Open:** 800 new requests per second, whatever happens. That is how a real crowd behaves.

We use k6's `constant-arrival-rate` (open). When k6 has no free virtual users left it reports `dropped_iterations`: past the limit.

## 3. Little's Law: capacity in one line
> work in progress = throughput × time per item

Six payment threads, 0.1 s each: at most 6 / 0.1 = 60 payments/s. We measured 52. A sale creates ~1,700 bookings in a few
seconds, so clearing them takes 1,700 / 52 ≈ 33 s, longer than our 30 s test hold. No tuning of Java code fixes that; only
more parallel work or shorter calls. In Kafka, more parallel work means **more partitions** (one thread per partition per group).

## 4. Cache stampede
A popular cache entry expires and every request misses at the same moment, so they all hit the database.
The fix is **single flight**: one caller loads, the rest wait for its result. Caffeine's `cache.get(key, loader)` does that.

Our case was nastier because of a feedback loop: Redis slow → timeouts → fall back to Postgres → more memory and load → Redis
calls even slower. **A fallback that costs more than the normal path can turn a slowdown into an outage.**

## 5. Why Lua in Redis?
Redis runs one command at a time, and a Lua script counts as one command. So "check that all three seats are free, then claim
them" cannot be interrupted. As separate commands, two users could both see "free". Two details in our scripts:
- **Compare-and-delete:** delete a claim only if we still own it. After ours expires, someone else may own the key.
- **Hash tag:** in `seatclaim:{42}:7` only `42` decides the Redis Cluster slot. All of a show's keys land on one node, which multi-key scripts require.

## 6. Virtual threads can still deadlock
Virtual threads are cheap because a blocked one steps off its *carrier* (a real thread) so another can run. When it cannot
step off, it is **pinned**. Since JDK 24 `synchronized` no longer pins, but blocking *during class loading* still does. If
every carrier is pinned waiting for a lock whose owner needs a carrier, everything stops. That hung `booking-service` once.

**How it was found:** `jstack <pid>` for the carriers, and `jcmd <pid> Thread.dump_to_file <file>` for virtual threads, which a
plain `jstack` does not list unless they are running. Take the dump *before* restarting: the evidence dies with the process.

## 7. Measuring honestly
- Discard the first run: a cold JVM is still loading and compiling classes.
- Alternate variants (A, B, B, A). A first comparison made our fixes look like a big regression; the machine was swapping.
- Prefer counts to timings where possible. "0 vs 4,000 rollbacks" does not depend on what else the laptop is doing.
- Test the test: we planted a double sale (and rolled it back) to prove the invariant check catches one.

## Interview questions
1. *How did you prove no double booking?* SQL invariants over seats, bookings and payments after every run, plus concurrency tests in CI style.
2. *Your p95 is bad. What do you do first?* Split the time by stage. Our saga took 20 s, of which almost all was waiting for a payment thread.
3. *Why keep Postgres if Redis is faster?* Redis can lose data; hold, booking and outbox must commit together. Redis only filters out losers.
4. *What happens if Redis dies mid-sale?* Holds continue through Postgres, seat maps come from memory or Postgres, and rate limiting stops.
5. *Can you just add Kafka partitions?* Yes, but keys move, so per-key order breaks for messages still in the topic.
6. *When would you not use the Redis gate?* When Postgres is not saturated: it adds complexity and slightly slows winners.
