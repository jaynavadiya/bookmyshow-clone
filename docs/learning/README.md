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

## Suggested study order for interviews
1. Core Java: 02 (lambdas), then collections and streams, then concurrency.
2. Spring: beans and DI, auto-configuration, MVC vs WebFlux (01), transactions.
3. Distributed: the ADRs 0004–0007 (concurrency, outbox, idempotency, saga).
