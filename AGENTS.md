# AGENTS.md — working agreement for this repo

Read this first in every session. Then read `docs/roadmap.md` (where we are) and
`docs/architecture.md` (how it fits together). Decisions live in `docs/decisions/`.

## What this project is

A **high-concurrency ticket booking engine** (BookMyShow-style) built as Spring Boot
microservices. The headline problem is the "Coldplay on-sale": tens of thousands of users
competing for the same few thousand seats in the same second, without ever selling a seat
twice. It is a portfolio project meant to show senior-level backend thinking: concurrency,
consistency, messaging, load testing, observability, and container orchestration.

Everything runs **locally and free**: Docker Compose for dev, `kind` for Kubernetes.
Manifests are written to also run unchanged on OpenShift.

## About the developer (how to work with them)

- ~2.5 years backend experience (Spring Boot, Liquibase, Solace, REST, OpenShift, Gradle).
- **New to:** Kafka, Redis, Kubernetes internals. Treat as a fresher on these: explain
  concepts from first principles when introducing them, with the "why", not just the "how".
- **Claude writes the code**; the developer reads every change thoroughly afterwards. So:
  - Keep changes in reviewable chunks; summarize what changed and where to start reading.
  - Explain every *major* decision (and the alternatives rejected) in chat, and record
    lasting ones as an ADR in `docs/decisions/`.
  - Comment code where the *why* is non-obvious (concurrency, transactions, retries).
    Don't comment the obvious.
- Goal: get a resume-ready MVP fast, then extend. Prefer depth on the core problem over
  breadth of features.

## Hard rules

1. **Extensibility first.** Adding a service or feature must not force a rewrite.
   - New services are created from Gradle convention plugins in `build-logic/`. A new
     service's `build.gradle.kts` should be a few lines.
   - Services share only **contracts** (event schemas, API DTOs) and **cross-cutting
     plumbing** (logging, error format) via `libs/`. Never share domain entities or
     databases between services.
   - Each service owns its schema; other services never read it directly.
   - Events are versioned (`BookingConfirmed.v1`); add fields, don't change meaning.
2. **Every change keeps docs current**: update `docs/roadmap.md` status; update
   `docs/architecture.md` when components/flows change; add an ADR for decisions.
   New jargon goes into `docs/glossary.md`. When code introduces a Java/Spring/infra concept the
   developer may not know, add or extend a study note in `docs/learning/` (concept from first
   principles, tied to the repo's code, plus likely interview questions) and index it in its README.
3. **Database changes only via Liquibase** changelogs. Never edit an applied changeset.
4. **Correctness over speed** in booking: no double-selling is a tested invariant
   (integration tests + k6 post-run verification).
5. **Containers must be OpenShift-compatible**: non-root, no fixed UID, writable dirs
   only under `/tmp` or volumes, liveness/readiness probes, resource requests/limits.
6. **Resource budget: the dev machine has 8 GB RAM.** Keep infra single-instance and
   heap-capped locally. Note memory impact when adding any component.
7. Commit only when asked. Branch off `main`; never commit to `main` directly.

## Stack (see `docs/decisions/0001-tech-stack.md`)

Java 25 · Spring Boot 4.x · Gradle (Kotlin DSL, multi-module) · PostgreSQL + Liquibase ·
Redis · Kafka (KRaft) · Spring Cloud Gateway · Elasticsearch + Kibana (+ Filebeat) ·
Micrometer/OpenTelemetry tracing · Testcontainers · k6 · Docker Compose · kind.

## Repo layout (target)

```
build-logic/            Gradle convention plugins (shared build config)
libs/                   shared contracts + cross-cutting plumbing (no domain logic)
services/
  api-gateway/
  catalog-service/
  booking-service/
  payment-service/
deploy/
  compose/              docker-compose for local infra + services
  k8s/                  Kubernetes manifests (kind; OpenShift-compatible)
load-tests/             k6 scripts
docs/                   architecture, roadmap, glossary, decisions (ADRs), learning (study notes)
```

## Common commands

```
./gradlew build                                   # compile + all tests
./gradlew :services:catalog-service:bootRun       # run one service
./gradlew :services:catalog-service:test          # test one service
docker compose -f deploy/compose/docker-compose.yml up -d     # start infra
docker compose -f deploy/compose/docker-compose.yml ps        # health
docker compose -f deploy/compose/docker-compose.yml down      # stop (keeps data); -v wipes
docker exec -it bms-postgres-1 psql -U catalog_svc -d bms     # DB shell as a service role
docker exec bms-kafka-1 /opt/kafka/bin/kafka-topics.sh --bootstrap-server localhost:9092 --list
curl localhost:8080/api/catalog/ping              # smoke test through the gateway
./scripts/demo-flow.sh                            # end-to-end: show → hold → payment → confirmed (needs all 4 services)
load-tests/stack.sh start && RATE=300 load-tests/run.sh flash-sale   # load test + invariant check (load-tests/README.md)
docker compose -f deploy/compose/docker-compose.yml --profile observability up -d --wait postgres redis kafka filebeat   # + Elasticsearch, Kibana (~1.9 GB; stop for tests)
deploy/k8s/cluster.sh up                          # everything on Kubernetes, gateway on 8088 (stop Compose first; ~3 GB of Docker's memory)
deploy/k8s/demo.sh crash                          # or rollout | scale: Kubernetes demos under load
BMS_PAYMENT_FAILURE_RATE=1.0 ./gradlew :services:payment-service:bootRun   # force payment failures
```

Ports: gateway 8080 (`GATEWAY_PORT` to override; the dev machine often has a node app on 8080),
catalog 8081, booking 8082, payment 8083, Postgres 15432 (`POSTGRES_PORT`; native Postgres on this Mac owns 5432/5433), Redis 6379,
Kafka 9092 (containers use `kafka:29092`), Kafka UI http://localhost:8090, Kibana http://localhost:5601, Elasticsearch 9200.
The shell's default `java` (JAVA_HOME) is 21: `bootRun` is fine (Gradle toolchain picks JDK 25), but
for `java -jar` use `/opt/homebrew/opt/openjdk@25/bin/java`.
