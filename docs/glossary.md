# Glossary

Plain-language definitions for terms used in this repo. Add terms as they appear.

## Booking domain
- **Hold:** temporary reservation of seats for one user while they pay. Expires after a TTL.
- **Oversell / double-sell:** the same seat sold to two people. The invariant we must never break.
- **Idempotency key:** client-generated unique ID sent with a request; if the same key arrives twice, the server returns the first result instead of doing the work again.

## Distributed systems
- **Contention:** many concurrent operations competing for the same data (e.g. the same seats).
- **Saga:** a multi-step business process across services, made of local transactions; failures are undone by *compensating* steps instead of a global rollback.
- **Transactional outbox:** write the event into an `outbox` table in the *same* DB transaction as the business change; a separate relay publishes it to Kafka. Prevents "DB updated but event lost" (and the reverse).
- **Replication:** copying data from a primary database to replicas. *Synchronous*: the primary waits for the replica to confirm (no data loss, slower). *Asynchronous*: doesn't wait (faster, replicas may lag).
- **Quorum:** in some distributed databases (Cassandra, etcd, ZooKeeper), a write is accepted only when a majority of nodes confirm it, so any majority you later read from includes at least one node with the latest value.
- **Single point of failure (SPOF):** a component whose failure takes the whole system down.

## Java / Spring
- **Functional interface:** an interface with exactly one abstract method (e.g. `KeyResolver`, `Function`, `Runnable`). See `learning/02`.
- **Lambda:** a short way to implement a functional interface inline: `x -> x * 2`.
- **Reactive (WebFlux):** non-blocking web stack on a few event-loop threads; results are `Mono` (0..1) or `Flux` (0..N). See `learning/01`.
- **Auto-configuration:** Spring Boot creating beans based on what's on the classpath and what you haven't defined yourself.

## Kafka
- **Topic:** a named stream of events (e.g. `booking.events`). Like a Solace topic, but stored durably as a log.
- **Partition:** a topic is split into partitions for parallelism; order is guaranteed only *within* a partition. Events with the same key (e.g. bookingId) go to the same partition.
- **Consumer group:** a set of instances sharing the work of reading a topic; each partition is read by exactly one member of the group.
- **Offset:** a consumer's position in a partition. Consumers can rewind and replay.
- **KRaft:** Kafka's built-in consensus mode; no ZooKeeper needed.

## Redis
- **Redis:** an in-memory key-value store. Very fast, used for caches, counters, locks, rate limits.
- **TTL:** time-to-live; Redis deletes the key automatically when it expires.

## Kubernetes
- **Pod:** smallest deployable unit: one or more containers sharing network/storage.
- **Deployment:** declares "run N copies of this pod" and handles rolling updates.
- **Service:** a stable network name/IP in front of a set of pods.
- **Probe:** liveness (restart me if I'm stuck) / readiness (don't send me traffic yet).
- **kind:** "Kubernetes in Docker": a local cluster whose nodes are Docker containers.
- **OpenShift:** Red Hat's Kubernetes distribution with stricter security defaults and extras (Routes, BuildConfigs).

## Added in Phase 1
- **Idempotent consumer:** a consumer that can safely receive the same event twice. Ours records each `eventId` in `processed_event` in the same transaction as the work; a duplicate hits the primary key and is skipped.
- **`FOR UPDATE SKIP LOCKED`:** Postgres row locking that skips rows another transaction has locked instead of waiting. Lets several workers drain one queue table without blocking or double-processing.
- **`acks=all` / idempotent producer:** the broker acknowledges a write only after all in-sync replicas have it; the idempotent producer attaches sequence numbers so a retried send isn't stored twice.
- **Offset commit:** a consumer telling Kafka "I've processed up to here". We commit only after successful processing (auto-commit off), so a crash means reprocessing, never skipping.
- **Dead-letter topic (DLT):** where events that keep failing are parked for inspection and replay, instead of blocking the partition or being dropped.
- **ProblemDetail (RFC 9457):** the standard JSON shape for HTTP errors (`type`, `title`, `status`, `detail`).
- **Testcontainers / `@ServiceConnection`:** tests start real Postgres/Kafka in Docker; `@ServiceConnection` wires their URLs into Spring Boot automatically.
- **Spring Boot auto-configuration:** a library registers configuration classes in `META-INF/spring/...AutoConfiguration.imports`; any app that has the jar on its classpath gets those beans automatically (that's how `libs/messaging` plugs in).
- **Cache-aside with TTL:** read from cache; on miss read the DB and store with an expiry. Stale for at most the TTL.
- **Lazy expiry:** treating a record as expired at read/write time (`held_until < now()`) instead of waiting for a cleanup job. The sweeper only tidies up afterwards.
- **`RETURNING`:** Postgres clause that returns the rows an INSERT/UPDATE/DELETE touched, saving a second query.
- **SEATS_LOST:** cancel reason when payment succeeds after the hold expired and another user already re-held the seats; the payment is refunded.
- **Compensating action:** the "undo" step of a saga, e.g. releasing seats and refunding when a later step fails.
- **Choreography vs orchestration:** in a choreographed saga each service reacts to others' events; in orchestration a central coordinator tells each service what to do next.
- **Token bucket (rate limiting):** each user has a bucket refilled at N tokens/s up to a burst capacity; each request takes a token; an empty bucket means `429 Too Many Requests`.
- **Exponential backoff:** waiting progressively longer between retries (500 ms, 1 s, 2 s…) so a struggling dependency isn't hammered.
- **Savepoint:** a marker inside a DB transaction you can roll back to without aborting the whole transaction.
- **2PC (two-phase commit):** a protocol for one atomic transaction across several systems; blocking and fragile, which is why microservices use sagas instead.

## Added in Phase 2
- **p50 / p95 / p99:** the latency that 50 / 95 / 99% of requests were at or below.
- **Open vs closed load model:** requests arrive at a fixed rate regardless of responses (open), or each user waits for a reply first (closed).
- **Coordinated omission:** a closed test slows down with the server, so it under-reports bad latency.
- **Invariant:** something that must always be true, e.g. "a seat has at most one confirmed booking".
- **Cache stampede:** a popular entry expires and all requests hit the database at once.
- **Single flight:** when many callers miss together, one loads and the others share its result.
- **Lua script (Redis):** several Redis operations run as one uninterruptible step.
- **Claim gate:** our optional Redis check that rejects a request before Postgres if a seat is already claimed.
- **Fail open:** when a protective component breaks, let requests through instead of blocking them.
- **Carrier thread / pinning:** virtual threads run on a few real "carrier" threads; a pinned one cannot give its carrier back while it waits.

## Added in Phase 3
- **Observability:** being able to tell from the outside (logs, traces, metrics) what a system is doing and why.
- **Trace / span:** a trace is one request's whole journey; a span is one step of it.
- **`traceparent`:** the standard (W3C) header carrying the trace id and parent span id to the next service.
- **Context propagation:** handing the trace over when work moves to another thread or service.
- **MDC:** a per-thread map whose entries the logger adds to every line, e.g. `traceId`.
- **Structured logging:** writing log lines as JSON fields instead of plain sentences, so they can be queried.
- **ECS (Elastic Common Schema):** agreed names for log fields, e.g. `service.name`, `log.level`.
- **Filebeat:** follows log files and ships new lines to Elasticsearch.
- **Inverted index:** a list of documents per value, which lets Elasticsearch search without scanning everything.
- **`text` vs `keyword`:** Elasticsearch field types: split into words for searching, or kept whole for exact match and grouping.
- **Data view (Kibana):** tells Kibana which indices to search, and which field is the time.

## Added in Phase 4
- **Desired state:** you declare what should run; Kubernetes keeps making reality match it.
- **Pod / Deployment / StatefulSet:** one running copy / "keep N identical copies" / copies with a fixed name and their own disk.
- **Service (Kubernetes):** a stable name and address in front of changing pods.
- **ConfigMap / Secret:** settings / passwords handed to pods. Secrets are only encoded, not encrypted.
- **Startup, readiness, liveness probe:** finished starting? may it get traffic? must it be restarted?
- **Request / limit:** resources reserved for a pod / the most it may use.
- **OOMKilled:** the container was stopped because it used more memory than its limit.
- **CrashLoopBackOff:** a container keeps dying, so Kubernetes waits longer between restarts.
- **Rolling update:** replacing pods gradually, new before old.
- **Graceful shutdown:** finish current requests, accept no new ones, then exit.
- **HPA (Horizontal Pod Autoscaler):** changes the number of copies based on measured load.
- **Kustomize:** builds the final YAML from a base plus small patches, without templates.
- **kind:** "Kubernetes in Docker", a cluster whose nodes are containers.
- **Consumer rebalance:** Kafka redistributing partitions when a consumer joins, leaves or is presumed dead.
