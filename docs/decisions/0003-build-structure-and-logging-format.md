# ADR 0003 — Monorepo build structure and log format

- **Status:** Accepted
- **Date:** 2026-12-22

## Decision 1: one repo, Gradle multi-module, convention plugins in `build-logic/`

- `build-logic/` is an *included build* holding three precompiled script plugins:
  - `bms.java-conventions`: toolchain 25, JUnit, compiler flags.
  - `bms.spring-service-conventions`: Boot plugin, Spring Cloud BOM, actuator, test deps.
    Deliberately **no web starter**: the gateway is reactive (WebFlux), the rest servlet (WebMVC).
  - `bms.library-conventions`: for shared `libs/*` modules (no boot jar).
- Versions live once, in `gradle/libs.versions.toml`.
- Result: a new service's build file is ~4 lines. Changing e.g. the Java version is a
  one-line change for every module.

**Rejected:** copy-pasted build files per service (drift); `allprojects {}`/`subprojects {}`
blocks in the root build (implicit, hard to reason about, discouraged by Gradle); one repo
per service (overhead for a solo project; shared contracts harder to evolve).

## Decision 2: Spring Boot's built-in ECS structured logging

`logging.structured.format.console: ecs` makes every log line a JSON object in
**Elastic Common Schema** (`@timestamp`, `log.level`, `service.name`, later `trace.id`).
Elasticsearch/Kibana understand these fields natively, so no Logstash parsing rules or
logback-encoder dependency are needed. Logs go to stdout (12-factor), which is also what
Kubernetes and Filebeat expect.

## Versions pinned
Spring Boot 4.2.1 · Spring Cloud 2026.0.1 (its BOM is built against Boot 4.2.1) ·
Gradle 9.9.4 · apache/kafka 4.4.0 · postgres 17 · redis 7 · kafbat/kafka-ui v1.5.1.
