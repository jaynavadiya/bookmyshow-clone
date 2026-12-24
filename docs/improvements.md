# Improvements log

Problems found while building this project: how they showed up, how the cause was found, what fixed it, and what
it proves. Newest phase last. Add an entry whenever something real breaks.

**Telling a story in an interview (about 90 seconds):** symptom → what I suspected → how I proved it → fix → result → what I
would do differently. Say "we measured", give one number, then stop and let them ask.

**Be ready to defend every story:** read the code it names first. AI wrote much of the code, so be honest if asked. What counts is
that you can explain the problem, the options and the trade-off.

## Pick a story by question

| Question | Story |
|---|---|
| "Tell me about a hard bug" | 4 (hang), 7 (logs that arrived late), 11 (42-second wait) |
| "A performance problem you solved" | 1 (payments), 2 (seat map), 6 (tracing cost) |
| "A time you were wrong" | 5 (misleading benchmark), 7 (first diagnosis incomplete), 12 (unfair comparison) |
| "What happens when a server dies?" | 10 (retry), 11 (Kafka timeout) |
| "A trade-off you made" | 3 (Redis gate), 8 (trace through the outbox) |
| "Something you could not fully solve" | 4 (hang) |
| "How do you know it is correct?" | 9 (testing the test) |

---

## Phase 2: load testing

### 1. Payments could not keep up
- **Symptom:** at 800 req/s the API looked fine, but bookings took 22–23 s (p95) to be confirmed. At 2,000 req/s two holds
  expired before they were paid.
- **Finding the cause:** split the time by stage. Almost all of it was waiting in Kafka for a free payment thread. The maths agrees:
  6 threads, each blocked ~100 ms per charge, can do at most 60/s. We measured 52/s.
- **Cause:** Kafka gives each partition to at most one thread of a consumer group, so 6 partitions capped us at 6 parallel payments.
- **Fix:** 24 partitions and 24 consumer threads.
- **Result:** p95 went from 22–23 s to 3–5 s.
- **Rejected:** a thread pool inside the consumer. We would have to keep per-booking order and track offsets ourselves.
- **Follow-up, "can you just add partitions in production?"** Not blindly. Keys move to other partitions, so one booking's events could be
  processed out of order. Let the topic drain first.
- **Code:** `Topics.java`, `BookingEventsListener`, ADR 0009.

### 2. The seat map ran out of memory
- **Symptom:** browsing at 400 req/s served only 54/s, p95 13.3 s, then `OutOfMemoryError`. Even though it was cached in Redis.
- **Cause:** a feedback loop. Each request copied a 470 KB response from Redis into the heap. Redis calls got slow and timed out, every
  request fell back to Postgres at once, and that used more memory, which slowed Redis calls further.
- **Fix:** a small in-memory cache (1 s) in front of Redis (2 s), with *single flight*: on a miss, one request loads and the rest share it.
- **Result:** all 400 req/s served, p95 6 ms.
- **Trade-off:** the map can be ~3 s old instead of ~2 s. Harmless, because the hold is always checked in Postgres.
- **Lesson:** a fallback that costs more than the normal path can turn a slowdown into an outage.
- **Code:** `SeatMapCache`, ADR 0009.

### 3. Is Redis faster than Postgres for holding seats?
- **Situation:** in a big sale most requests lose, and each loser still opened a transaction and rolled it back.
- **What we built:** a Redis Lua script that claims all requested seats or none, in front of Postgres. Redis can only say "no" early;
  Postgres still decides, so losing Redis data cannot sell a seat twice.
- **Result at overload:** 1.2–1.6x the throughput, about half the p95, and 0 rollbacks instead of 4,000–8,000, in 3 of 3 paired runs.
- **The interesting part:** it is **off by default**. At 800 req/s there was no reliable difference, and the median winner got slightly slower.
- **Detail worth knowing:** the claim belongs to `userId:idempotencyKey`, not the booking id. Otherwise a double-click would be rejected by its own first request.
- **Code:** `RedisSeatClaimGate`, `claim-seats.lua`, ADR 0008.

### 4. booking-service froze at startup (cause found, fix not proven)
- **Symptom:** once, a traffic spike right after startup froze the service: no HTTP, no Kafka, not even a clean shutdown.
- **Finding the cause:** took a thread dump *before* restarting. All 8 carrier threads (the real threads that run virtual threads) were stuck
  waiting for locks, one of them inside Spring Boot's loader for packed jars. The lock's owner was ready to run but had no carrier left.
- **Cause:** a virtual thread that blocks while loading a class is *pinned*: it cannot give its carrier back. Enough of them is a deadlock.
- **Mitigation:** run the jar extracted, so that loader and its lock are not used. Spring recommends this for containers anyway.
- **Be honest:** 28 cold starts (14 packed, 14 extracted) never reproduced it, so the fix is reasoned, not proven.
- **Lesson:** the evidence dies with the process. Dump first, restart second.

### 5. A benchmark that lied
- **Symptom:** the first before/after comparison said our fixes made things much slower.
- **Cause:** not the code. The laptop was swapping: the *same* build gave a p95 of 599 ms and then 46 ms.
- **Fix:** alternate builds (A, B, B, A), throw away the warm-up run, and trust counts (rollbacks, violations) over timings.
- **Lesson:** before explaining a result, check that running the same thing twice gives the same result.

---

## Phase 3: observability

### 6. Adding tracing cut throughput by about 30%
- **Symptom:** a routine before/after load test: 505 and 452 req/s with tracing, 754 and 631 without.
- **Finding the cause:** latency was too noisy (swapping again), so we measured **CPU time per request** below saturation and turned off one
  suspect at a time, repeating the runs. The gateway's CPU per request was up about 60%.
- **Cause:** one setting, `spring.reactor.context-propagation: auto`. It restores the trace on *every* reactive step. We had enabled it so that
  a single log line could read the trace id.
- **Fix:** read the trace id from the request itself, in that one place.
- **Result:** no measurable throughput difference any more. About 10–15% extra CPU per request remains (an estimate, the noise is large).
- **Lesson:** observability has a cost, so load-test it like any feature.
- **Code:** `RequestLogFilter`, ADR 0010.

### 7. Logs that reached Kibana only after the service stopped
- **Symptom:** the end-to-end check found 1 log line for a booking instead of 5. All unit tests, and an earlier check with sample files, had passed.
- **Wrong turn:** the container saw an old, shorter file, so we recreated the file at each start instead of emptying it. It still failed.
- **Finding the cause:** compared the file size on the Mac and inside the container every 5 s. The Mac said 125 KB, the container said 0, for over a minute.
- **Cause:** Docker Desktop does not tell a container that a file has grown while a Mac process keeps it open.
- **Fix:** the start script touches the log files every 2 s, which refreshes the container's view. Only needed on a Mac.
- **Result:** all 5 lines found within 6–11 s, and every log line indexed, across two restarts.
- **Lesson:** test with the real thing at least once. Sample files were closed after writing; real logs stay open.

### 8. The trace id broke at the outbox
- **Problem (seen at design time, not a production bug):** the request only writes a row; a background job sends it to Kafka later, on another thread.
  Automatic tracing would attach the *job's* trace: an id on every line, but the wrong one.
- **Fix:** store the request's `traceparent` in the outbox row, and send it as the Kafka header.
- **Result:** one id from the HTTP request to the final confirmation, tested for each hop.
- **Known gap:** an expired hold is cancelled by another job with its own trace, so we also log `bookingId`.
- **Lesson:** anything that must survive until later has to be stored with the work.
- **Code:** `OutboxWriter`, `OutboxRelay`, `TraceContexts`, ADR 0010.

---

## Phase 4: Kubernetes

### 10. A crashed pod gave users errors
- **Symptom:** killing one of two booking pods with `kill -9` during a sale made the gateway answer `500` for requests that were in flight.
- **Fix:** the gateway retries on a broken connection, and another pod answers.
- **Why retrying a POST is safe here:** each booking request has an `Idempotency-Key`. If the dead pod had already saved the booking, the retry returns
  that same booking instead of making a second one.
- **Result:** the same test at 200 req/s: 6 errors without the retry, 0 in 8,000 requests with it.
- **Trade-off:** only broken connections are retried. Retrying timeouts or 5xx would add load to a service already in trouble.
- **Code:** `api-gateway/application.yml`, `GatewayIntegrationTests`, ADR 0011.

### 11. After a crash, some bookings waited 42 seconds
- **Symptom:** the crash test had 0 errors and looked perfect. But p95 time to confirmation was 42 s, with a median of 0.4 s.
- **Cause:** Kafka's session timeout is 45 s by default. Until then it believes the dead pod is alive, and its messages wait.
- **Fix:** 10 s, with a heartbeat every 3 s.
- **Result:** p95 5-7 s. The logs show the other pod taking over about 10 s after the crash.
- **Be honest:** the 42 s run was at 80 req/s and the 5-7 s run at 200 req/s, one run each. The timeout explains the size of the gap; it is not a controlled comparison.
- **Trade-off:** a pod frozen for more than 10 s is treated as dead. Safe, because processing an event twice changes nothing.
- **Lesson:** "no errors" is not "no problem". Look at the slow tail too.

### 12. The new pod had almost nothing to do
- **Symptom:** after scaling from 1 to 2 copies, the new one got 10% of the bookings in one run.
- **Cause:** Kubernetes balances *connections*, not requests, and the gateway kept its old connections open.
- **Fix:** the gateway renews connections every 10 s. The new pod then got 37% and 47%.
- **Be honest:** without the fix another run gave 47%, by luck. Two runs each show it is unreliable, not an exact number.
- **My wrong turn:** I first compared the pods' totals (66 against 2,011). Most seats had been sold before the second pod existed, so that proved nothing.

### 13. Autoscaling is too slow for a ticket sale
- **Finding:** from the first request to a second copy being ready took 53 s. By then most seats were gone.
- **Side effect:** while the new JVM was starting, Redis calls from the gateway's rate limiter timed out (22 in one second, limit 200 ms). It lets requests through
  when Redis does not answer, so no user saw an error, but nobody was rate-limited in that moment. Probably the new JVM took the CPU; not proven.
- **Lesson:** CPU autoscaling suits load that grows over minutes. For a known start time, scale up before it.

### 14. The cluster collapsed on the laptop
- **Symptom:** at only 80 req/s most requests timed out, and Docker stopped answering. The same machine had handled 450+ req/s without Kubernetes.
- **Finding the cause:** measured instead of guessing. macOS was moving about 160 MB/s to and from swap. The Mac had been on for 84 days.
- **What made it worse:** updating all four services at once started eight JVMs, and my own demo script ran `kubectl` every second.
- **Fix:** restart, smaller heaps, cheaper health checks, and only booking-service updates "new before old".
- **Result:** 200 req/s, 0 errors, p95 47 ms, even with a pod killed halfway.
- **Lesson:** zero-downtime updates need spare memory. Plan capacity for the update, not only for normal running.

---

## Across phases

### 9. Proving that no seat is sold twice, and testing the test
- After every flash-sale run, 8 SQL checks compare seats, bookings, payments and refunds. In Phase 2: 77,226 bookings, 0 seats sold twice.
- A check that always says "OK" is worthless, so we planted a double sale and a missing refund inside a transaction. The checks caught both, and
  we rolled it back.

## Numbers that are safe to quote
- 0 seats sold twice in 77,226 bookings (Phase 2 load tests, including overload).
- Booking confirmation p95 from 22–23 s to 3–5 s.
- Seat map from 54 req/s and a crash to 400 req/s served.
- **Do not quote** absolute latencies as what the system can do: everything ran on one swapping 8 GB laptop.

## Template
```
### N. Title
- **Symptom:**
- **Finding the cause:**
- **Cause:**
- **Fix:**
- **Result:** (a number)
- **Rejected / trade-off:**
- **Lesson:**
- **Code:**
```
