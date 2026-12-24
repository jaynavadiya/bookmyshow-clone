# Learning notes

Study notes tied to **this repo's code**. Each note explains the Java / Spring / infra concept
behind a piece of code, the "why", and the interview questions it tends to attract.

How these differ from the other docs:
- `decisions/` (ADRs) record **what we chose and why**: short, for future maintainers.
- `glossary.md` gives **one-line definitions**.
- `learning/` **teaches the concept** from first principles, with examples, for interview prep.

## Index

| # | Note | Concepts | Where in the code |
|---|------|----------|-------------------|
| 01 | [Gateway rate limiting & reactive Spring](01-gateway-rate-limiting-and-reactive.md) | token bucket, Redis + Lua atomicity, Spring Cloud Gateway filters, WebFlux vs MVC, `Mono`/`Flux`, virtual threads | `services/api-gateway` |
| 02 | [Lambdas & functional interfaces](02-lambdas-and-functional-interfaces.md) | functional interface, lambda syntax, method references, `java.util.function`, effectively final | `RateLimitConfig.userKeyResolver()` |
| 03 | [Load testing & finding bottlenecks](03-load-testing-and-bottlenecks.md) | percentiles, open vs closed load, Little's Law, cache stampede, Redis Lua claims, virtual-thread pinning | `load-tests/`, `SeatMapCache`, `RedisSeatClaimGate` |
| 04 | [Observability: logs & traces](04-observability-logs-and-traces.md) | trace/span/`traceparent`, MDC, tracing through an outbox, structured logging, Elasticsearch/Kibana/Filebeat basics | `libs/messaging`, `RequestLogFilter`, `deploy/compose/observability` |
| 05 | [Kubernetes from zero](05-kubernetes-basics.md) | desired state, pods/deployments/services, probes, requests and limits, zero-downtime updates, autoscaling | `deploy/k8s`, `deploy/docker/Dockerfile`, `WarmUp` |

## Suggested study order for interviews
1. Core Java: 02 (lambdas), then collections and streams, then concurrency.
2. Spring: beans and DI, auto-configuration, MVC vs WebFlux (01), transactions.
3. Distributed: the ADRs 0004–0009 (concurrency, outbox, idempotency, saga, Redis gate).
4. Performance: 03, then `docs/load-test-results.md`.
5. Operations: 04 (logs and tracing), then 05 (Kubernetes) with the real logs in `docs/kubernetes-logs.md`.
