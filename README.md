# Ticket booking engine for flash sales

Thousands of people want the same few thousand seats in the same second. This backend, modelled on BookMyShow, sells each seat **once**,
gives seats back when payment fails, and keeps selling when a server dies mid-sale.

**Java 25 · Spring Boot 4 · PostgreSQL · Kafka · Redis · Kubernetes · Elasticsearch/Kibana · k6**

| What was tested | Result |
|---|---|
| Seats sold twice in 77,226 bookings over 55 load-tested shows, some far beyond capacity | **0** |
| Errors users saw when a booking pod was killed mid-sale (200 requests/s, 8,000 requests) | **0** |
| Errors users saw while a new version was rolled out mid-sale (4,801 requests) | **0** |
| Time from holding a seat to confirmed, p95, after fixing the payment bottleneck (800 requests/s) | **22-23 s → 3-5 s** |
| Seat map at 400 requests/s, after fixing a cache stampede | **out of memory → p95 6 ms** |

Everything ran on one 8 GB laptop, load generator included. Read the counts and the before/after differences, not the absolute speeds:
[how it was measured](docs/load-test-results.md).

![A booking pod is killed during a sale; Kubernetes restarts it and no seat is sold twice](docs/images/crash-demo.gif)
*A real run at 80 requests/s, with the waits shortened. A `409` is a correct answer: the seat was already taken.*

## How it works

```mermaid
flowchart LR
    client([Client / k6]) --> gw[api-gateway<br/>routing, rate limit, retry]
    gw --> cat[catalog-service<br/>venues, shows, prices]
    gw --> book[booking-service<br/>seat holds, bookings]
    cat --> pg[(PostgreSQL<br/>one schema per service)]
    book --> pg
    pay[payment-service<br/>mock payments, refunds] --> pg
    gw <-. rate limits .-> redis[(Redis)]
    book <-. seat-map cache .-> redis
    cat -- ShowScheduled --> kafka{{Kafka}}
    kafka <-- booking and payment events --> book
    kafka <-- booking and payment events --> pay
```

1. **Hold:** one database transaction holds the seats, creates the booking and stores the event to send. The user gets `201` with status `PENDING`, or `409` if a seat is gone.
2. **Pay:** Kafka carries the event to payment-service, which charges once per booking.
3. **Finish:** the result comes back through Kafka. Paid seats become `BOOKED`; if payment fails or the hold runs out, they go back on sale.

### Why a seat cannot be sold twice

The check and the change are a single SQL statement, so there is no gap between them for another buyer to slip into:

```sql
UPDATE show_seat
SET    status = 'HELD', hold_id = :holdId, held_until = now() + :ttl
WHERE  show_id = :showId AND seat_id IN (:seatIds)
  AND  (status = 'AVAILABLE' OR (status = 'HELD' AND held_until < now()))
```

If it changes fewer rows than seats requested, everything rolls back. PostgreSQL is always the judge. Redis only makes things faster, so losing it cannot cause a double sale.

### What happens when something goes wrong

| Problem | What the system does |
|---|---|
| User double-clicks or the client retries | The `Idempotency-Key` returns the same booking instead of a second one |
| Service dies after saving a booking, before sending its event | The event was saved in the same transaction (outbox) and is sent later |
| Kafka delivers an event twice | Each consumer remembers processed events and skips the repeat |
| Payment succeeds after the hold has expired | The booking is confirmed only if it still owns its seats; otherwise it is cancelled and the money refunded |
| Redis is down | Seat holds continue through PostgreSQL; rate limiting pauses |
| A booking pod dies | The gateway retries on another pod, Kafka hands over its work, Kubernetes restarts it |

One trace id follows a booking through all services and Kafka. [Real logs of a booking that outlived its pod](docs/kubernetes-logs.md).

## Run it

You need Docker, JDK 25, `curl` and `jq`. The load tests also need [k6](https://k6.io), and Kubernetes needs `kind` and `kubectl`.

**Make one booking** with Docker Compose:
```bash
docker compose -f deploy/compose/docker-compose.yml up -d --wait postgres redis kafka
./gradlew bootJar
load-tests/stack.sh start                                    # the four services, gateway on port 8088
GATEWAY_URL=http://localhost:8088 ./scripts/demo-flow.sh     # hold, pay, confirm; then a second user tries the same seats
RATE=300 load-tests/run.sh flash-sale                        # a sale, followed by the "no seat sold twice" checks
load-tests/stack.sh stop
docker compose -f deploy/compose/docker-compose.yml stop     # before starting Kubernetes: both do not fit in 8 GB
```

**Kill a server mid-sale** on a local Kubernetes cluster, as in the recording:
```bash
deploy/k8s/cluster.sh up         # a few minutes the first time
deploy/k8s/demo.sh crash         # or: rollout, scale
deploy/k8s/cluster.sh down       # deletes the cluster and its data
```

**Run the tests** with `./gradlew build`. They use real PostgreSQL, Redis and Kafka in containers, and include 100 users racing for one seat.

## Decisions worth reading

Each one lists the alternatives and why they lost.

| Question | Decision |
|---|---|
| How do you stop double sales? | [Atomic update in PostgreSQL](docs/decisions/0004-seat-hold-concurrency.md), not locks in Java or Redis |
| How do the database and Kafka stay in agreement? | [Transactional outbox](docs/decisions/0005-events-outbox-and-contracts.md) |
| What if payment and hold expiry collide? | [Saga with refunds](docs/decisions/0007-payment-saga.md) |
| Would Redis make holds faster? | [Built and measured](docs/decisions/0008-redis-lua-claim-gate.md): 1.2-1.6x the throughput, but only under overload, so it is off by default |
| What broke under load? | [Two bottlenecks and their fixes](docs/decisions/0009-load-test-fixes.md) |
| How does it survive crashes and updates? | [Kubernetes setup](docs/decisions/0011-kubernetes.md) |

More: [architecture](docs/architecture.md) · [all decisions](docs/decisions) · [load tests](load-tests/README.md) · [roadmap](docs/roadmap.md)

## What it does not do

- Payments are simulated and there is no login: the user id is a plain request header.
- PostgreSQL, Kafka and Redis run as single copies, so they are not highly available.
- The Kubernetes files follow OpenShift's security rules, but have not been run on a real OpenShift cluster.
- Autoscaling took 53 s to add a copy, too slow for a flash sale. For a known start time, scale up beforehand.
