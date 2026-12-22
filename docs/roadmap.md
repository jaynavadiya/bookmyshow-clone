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

## Phase 1 — Core booking (the heart) ⏭️
- catalog-service: venues, shows, seat layout; Liquibase; seed data for a "big show"
- booking-service: seat inventory, hold with TTL, booking lifecycle, idempotency keys
- ADR: concurrency strategy for seat holds
- Transactional outbox + relay → Kafka
- payment-service: mock gateway (latency/failure knobs), idempotent consumer
- Saga completion/compensation; hold-expiry sweeper
- api-gateway: routing + rate limiting
- Testcontainers integration tests incl. a concurrent "no double-sell" test

## Phase 2 — Load testing 📋
- k6 scenarios: browse, flash-sale spike on one show, payment failures
- Post-run invariant check: zero seats sold twice
- Record results (throughput, p95/p99) in `docs/load-test-results.md`; fix bottlenecks; re-run

## Phase 3 — Observability 📋
- Elasticsearch + Kibana + Filebeat in compose
- Trace propagation across HTTP and Kafka; traceId in every log line
- Kibana saved searches/dashboard for a booking's journey and error rates

## Phase 4 — Kubernetes 📋
- kind cluster; manifests per service (OpenShift-compatible); infra in-cluster
- Probes, resource limits, ConfigMaps/Secrets, HPA demo
- (Optional) Helm or Kustomize

## Phase 5 — Resume-ready polish 📋
- README: architecture diagram, how to run, load test numbers, demo GIF
- Resume bullets drafted from real numbers

## Phase 6+ — Extensions (backlog) 📋
- Virtual waiting room / queue for on-sale spikes
- Resilience4j circuit breakers, retries, bulkheads
- notification-service (Kafka consumer)
- Auth (Keycloak/JWT)
- Read replica for catalog; DB per service as separate instances
- OpenShift deployment (Developer Sandbox or OpenShift Local on a bigger machine)
