# ADR 0011 — Running on Kubernetes (kind)

- **Status:** Accepted
- **Date:** 2026-12-24

## Context
We want to show self-healing, zero-downtime updates and autoscaling, on a laptop where Docker has 3.8 GB, with manifests that stay valid on
OpenShift.

## Decisions

**1. One kind node with everything in it.** `deploy/k8s/cluster.sh up` creates it. Rejected: minikube/k3d (equally fine; kind is the
usual choice for CI), infrastructure left in Compose (less to learn, and networking from pods to the host differs per platform).

**2. Kustomize, not Helm.** Plain YAML plus patches, built into `kubectl`. Layout: `base/` (services, any cluster), `infra/`
(single-copy Postgres, Redis, Kafka), `kind/` (laptop-only overlay). Rules shared by all services are written once in `base/common-patch.yaml`.

**3. One Dockerfile for all services.** The jar is built by Gradle outside, then unpacked into layers. Runs as any non-root user with a
read-only file system. The namespace enforces the `restricted` pod security standard.

**4. Probes.** Startup and liveness only ask whether the process answers. **Liveness never checks Postgres or Kafka**: restarting us
does not repair them.

**5. Updates without lost requests:** surge one pod, `preStop` pause of 5 s, graceful shutdown, 45 s grace period. On kind only booking-service
does this; the others use `Recreate`, because eight JVMs at once overloaded the laptop.

**6. Warm-up before ready** (`WarmUp.java`): booking-service sends itself 200 harmless requests one after another, so the first real users do
not meet a cold JVM.

**7. The gateway retries broken connections to booking-service.** A pod that dies mid-request used to give the user a `500`. Repeating the
POST is safe because of the `Idempotency-Key` (ADR 0006): at worst the retry returns the booking the first attempt had made.
Same crash test at 200 req/s: 6 errors without the retry, 0 with it. Only broken connections are retried. Timeouts and 5xx answers are not, since repeating those adds load to a service in trouble.

**8. The gateway renews its connections every 10 s.** Kubernetes chooses a pod when a connection is *opened*, so long-lived connections
keep using the old pods. In a new sale with a second copy just added, that copy got 47% and 10% of the holds in two runs without renewal, and
37% and 47% with it. Only two runs each, but without renewal the split is a matter of luck. Rejected for now: a service mesh or client-side balancing.

**9. Kafka session timeout 10 s instead of 45 s** (booking and payment). Until it expires, a crashed consumer's messages wait. After a crash,
p95 time to confirmation fell from 42 s (at 80 req/s) to 5-7 s (at 200 req/s), one run each. Trade-off: a pod that freezes for more than 10 s is treated as dead and its messages are
processed by another. That is safe, because consumers are idempotent (ADR 0005).

**10. Autoscaling on CPU, 1 to 2 copies** of booking-service, target 50% of the requested CPU. Applied only by the demo.
It needed 53 s from the first request to notice the load and get a second copy ready, by which time most seats were sold. **For an on-sale, scale up beforehand**;
CPU autoscaling is for slower growth.

## Consequences
- The log stack does not fit next to the cluster. Use `kubectl logs`; `traceId` works the same.
- The infrastructure has one copy of everything: a Postgres restart is an outage. Real clusters would use operators or managed services.
- Passwords are created by the script and are for local use only.
- Two booking-service copies use up to 40 database connections, plus 20 during an update. Postgres allows 100, so scaling further needs smaller
  pools or PgBouncer.
- Results and sample logs: [`kubernetes-logs.md`](../kubernetes-logs.md).
