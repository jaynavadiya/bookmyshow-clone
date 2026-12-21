# ADR 0001 — Technology stack

- **Status:** Accepted
- **Date:** 2026-12-21

## Context

Portfolio project to demonstrate Java/Spring microservices, messaging, containers and
orchestration for an internal move to a team using those technologies. Constraints:
free, fully local, a dev machine with 8 GB RAM, and an MVP ready quickly.

## Decision

| Concern | Choice | Why | Rejected alternatives |
|---|---|---|---|
| Language/runtime | Java 25 | Latest LTS; virtual threads mature | Java 21: fine, but 25 is installed and current |
| Framework | Spring Boot 4.x | Industry standard; matches experience | Quarkus/Micronaut: less common in job specs |
| Build | Gradle, Kotlin DSL, multi-module + convention plugins | Matches experience; convention plugins make new services trivial | Maven; separate repo per service (overhead for a solo project) |
| Database | PostgreSQL | Strong transactional guarantees, row locking, `SKIP LOCKED` | MySQL: fine, Postgres is more common for this |
| Migrations | Liquibase | Matches experience | Flyway |
| Messaging | Kafka (KRaft mode, single broker locally) | Most requested in job specs; durable log + replay; complements existing Solace experience | Solace (already on resume), RabbitMQ |
| Cache / fast state | Redis | Caching, rate limiting, potential seat-hold store | Caffeine only (not shared across instances) |
| Gateway | Spring Cloud Gateway | Spring-native; Redis rate limiter built in | Nginx/Kong (less to learn about Spring) |
| Logging | Elasticsearch + Kibana + Filebeat | Widely used in industry (and at current employer); learning goal | Grafana Loki (lighter; may add later for metrics) |
| Tracing | Micrometer Tracing + OpenTelemetry | Standard; puts traceId in logs | — |
| Testing | JUnit 5, Testcontainers | Real Postgres/Kafka/Redis in tests | H2/embedded fakes (hide real behaviour) |
| Load testing | k6 | Scriptable in JS, great reporting, already installed | JMeter, Gatling |
| Local orchestration | Docker Compose (dev), kind (Kubernetes) | Free, light enough for 8 GB | OpenShift Local/CRC: needs ~10–11 GB RAM; minikube |

## Consequences

- Elasticsearch is memory-hungry: heap capped at ~512 MB–1 GB locally; ELK may be run
  only when needed.
- kind is plain Kubernetes. To keep the OpenShift path open, manifests must follow
  OpenShift's restricted security rules (non-root, arbitrary UID).
- Spring Boot 4.x is recent: Spring Cloud compatibility must be verified and pinned in
  Phase 0.
