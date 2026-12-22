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
