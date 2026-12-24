# Roadmap

> Update this in the same change that moves work forward.
> ✅ done · 🚧 in progress · ⏭️ next · 📋 planned

## Phase 0 — Foundation ✅
- ✅ Scope agreed, stack decided (ADR 0001, 0002), docs skeleton
- ✅ Restructure into Gradle multi-module: `build-logic/` convention plugins, `services/`, `libs/`
- ✅ Versions pinned: Spring Boot 4.2.1 + Spring Cloud 2026.0.1, Gradle 9.9.4 (ADR 0003)
- ✅ `deploy/compose`: Postgres (per-service schemas/users), Redis, Kafka (KRaft), Kafka UI
- ✅ Each service boots, has liveness/readiness probes, ECS JSON logs; gateway routes /api/catalog, /api/bookings
- ✅ Kafka intro (chat + glossary); Redis intro comes with Phase 1

## Phase 1 — Core booking (the heart) ✅
- ✅ ADRs 0004 (seat holds: atomic conditional UPDATE) and 0005 (envelope, outbox, idempotent consumers)
- ✅ libs/event-contracts + libs/messaging (outbox relay, processed_event)
- ✅ catalog-service: venues, sections, seats, events, shows; Liquibase; seeded 5,000-seat venue; ShowScheduled via outbox
- ✅ booking-service: ShowScheduled consumer → show_seat inventory; seat-map endpoint
- ✅ Testcontainers integration tests (Postgres + Kafka), incl. duplicate-event test
- ✅ booking-service: holds (ADR 0004), idempotent booking API (ADR 0006), confirm/cancel, expiry sweeper, Redis seat-map cache
- ✅ Concurrency tests: 100 users → 1 seat = exactly one winner; 200 random overlapping holds keep all invariants
- ✅ Outbox relay sends batches asynchronously
- ✅ payment-service: mock gateway (latency/failure knobs), idempotent by bookingId, refunds (ADR 0007)
- ✅ Saga completion/compensation (payment results → confirm/cancel, refunds)
- ✅ Dead-letter topics with exponential-backoff retries; all topics declared with 6 partitions
- ✅ `scripts/demo-flow.sh` end-to-end demo
- ✅ api-gateway: per-user rate limiting (Redis token bucket)

## Phase 2 — Load testing ✅
- ✅ `load-tests/`: k6 flash sale and browsing, service runner, payment-failure variant
- ✅ Invariant check after every flash sale: zero seats sold twice (8 checks over seats, bookings, payments)
- ✅ Results in `docs/load-test-results.md`
- ✅ Fixed: payment throughput, seat-map stampede (ADR 0009), missing `hold_id` index
- ✅ Redis-Lua claim gate built and compared with Postgres only (ADR 0008); optional, off by default
- ⚠️ Open: one unreproduced startup hang (virtual threads + packed jar); mitigated by running extracted jars

## Phase 3 — Observability ✅
- ✅ One `traceId` across HTTP, the outbox and Kafka, tested per hop; returned to the client as `X-Trace-Id` (ADR 0010)
- ✅ Searchable logs: every booking and payment state change has a `bookingId`; one request line at the gateway
- ✅ Elasticsearch + Kibana + Filebeat as an opt-in Compose profile
- ✅ Measured the cost under load and removed most of it (`load-test-results.md`)
- ✅ Kibana: "Booking journey" and "Errors and warnings" searches, "BMS overview" dashboard

## Phase 4 — Kubernetes ✅
- ✅ `deploy/k8s/cluster.sh up`: kind cluster with all services, Postgres, Redis and Kafka (Kustomize, ADR 0011)
- ✅ Images: non-root, read-only file system, extracted jars; also run with a random OpenShift-style user id
- ✅ Probes, requests/limits, ConfigMap/Secrets, warm-up before ready, graceful shutdown
- ✅ Demos under load (`demo.sh crash|rollout|scale`): 0 user-visible errors, 0 seats sold twice (`kubernetes-logs.md`)
- ✅ Fixed on the way: gateway retry on broken connections, Kafka session timeout, connections that ignored new pods
- Not done: running on a real OpenShift cluster (backlog)

## Phase 5 — Resume-ready polish ✅
- ✅ README: what it proves, architecture diagram, failure handling, how to run, decisions, limits
- ✅ Recording of a real crash demo (`docs/images/crash-demo.gif`)

## Phase 6+ — Extensions (backlog) 📋
- Gzip the cached seat map; batch claim releases in the expiry sweeper
- Trace timeline (Jaeger) and metrics (Prometheus/Grafana)
- DLT replay tooling; outbox cleanup job
- Idempotency: reject same key with different body (422)
- Virtual waiting room / queue for on-sale spikes
- Resilience4j circuit breakers, retries, bulkheads
- notification-service (Kafka consumer)
- Auth (Keycloak/JWT)
- Read replica for catalog; DB per service as separate instances
- OpenShift deployment (Developer Sandbox or OpenShift Local on a bigger machine)
