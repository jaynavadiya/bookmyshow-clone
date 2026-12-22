# ADR 0002 — One Postgres instance, schema per service (for now)

- **Status:** Accepted
- **Date:** 2026-12-21

## Context

Microservices should each own their data. Production systems also need high
availability (HA): replicas, failover, sometimes read replicas for scale. Our dev machine
has 8 GB RAM and must also run Kafka, Redis, Elasticsearch, and four services.

## Decision

Run **one** Postgres instance locally. Each service gets its **own schema and its own
DB user**, granted access only to that schema.

## Why this is acceptable

- **Ownership is enforced by credentials**, not by separate servers. booking-service
  physically cannot query `catalog.*`. That is the boundary that matters for design.
- **Replication is an operational concern, not an application-design concern.** Our code
  talks to "a Postgres endpoint". Swapping that endpoint for a primary with streaming
  replicas and automatic failover (e.g. Patroni, CloudNativePG on Kubernetes, or a managed
  service like RDS) changes infrastructure and config, not services.
- The thing this project demonstrates, **correctness under contention**, happens on the
  primary (all writes go there regardless of replica count).

## What production would look like (and what we will talk about in interviews)

- **Primary + synchronous standby** for failover without data loss, plus async **read
  replicas** for read-heavy traffic (catalog browsing).
- Reads from a replica can be **stale** (replication lag), so anything that decides
  seat availability must read from the primary. Catalog browsing can tolerate staleness.
- Possibly separate instances per service so one service's load can't starve another.

## Consequences

- Single point of failure locally: accepted for dev.
- Splitting later = new instance + change the JDBC URL per service. No code change.
- Possible Phase 6 extension: add a read replica for catalog and route reads to it, to
  demonstrate read/write splitting and replication lag.
