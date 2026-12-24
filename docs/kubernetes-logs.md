# Kubernetes at work: real logs, explained

Recorded on 2026-12-24 with `deploy/k8s/demo.sh`: one booking-service crash, one update and one scale-up, each during a k6 ticket sale.
Raw files are in [`kubernetes-logs/`](kubernetes-logs/). Times are UTC. Concepts: [`learning/05`](learning/05-kubernetes-basics.md).

| Demo | Requests | Errors seen by users | Seats sold twice |
|---|---|---|---|
| Pod killed with `kill -9` (200 req/s) | 8,000 | 0 | 0 |
| New version rolled out (80 req/s) | 4,801 | 0 | 0 |
| Autoscaling 1 → 2 copies (150 req/s) | 13,500 | 0 | 0 |

These show recovery, not top speed: everything ran on one 8 GB laptop.

## 1. A pod crashes in the middle of the sale
[`crash-timeline.txt`](kubernetes-logs/crash-timeline.txt)
```
17:20:53  ...-5blff ready=1/1 Running restarts=1
17:20:53  ...-6gsgf ready=1/1 Running restarts=0
17:21:08  >>> killing ...-5blff without warning (like a crash)
17:21:10  ...-5blff ready=0/1 Error restarts=1
17:21:12  ...-5blff ready=0/1 CrashLoopBackOff restarts=1
17:21:20  ...-5blff ready=0/1 Running restarts=2
17:21:33  ...-5blff ready=1/1 Running restarts=2
```
- **`ready=0/1`** is the important part: Kubernetes stops sending traffic to that pod. The other one carries on alone.
- **`CrashLoopBackOff`** sounds alarming but means "it died more than once, so I wait a little before trying again". (It had also been killed in an earlier test.)
- **`Running` but still `0/1`** from 17:21:20 to 17:21:33: the process exists, but it is starting and warming up. Running is not the same as ready.
- Nobody typed a command to bring it back. 25 seconds from kill to ready.

## 2. One booking that outlived its pod
[`crash-one-booking.jsonl`](kubernetes-logs/crash-one-booking.jsonl): all lines with `traceId` `1cd54d10446933fa80e6e903a304ac4b`.
```
17:21:09.569  booking-service-...-5blff   Booking held                         <- this pod dies a moment later
17:21:09.570  api-gateway                 Request handled (201)
17:21:10.113  payment-service-...-8ll48   Payment succeeded                    <- pod 5blff is already dead
17:21:19.611  booking-service-...-6gsgf   Payment success received: CONFIRMED  <- the OTHER pod finishes the job
17:21:19.611  booking-service-...-6gsgf   Booking confirmed
```
This is the whole architecture in five lines:
- The booking survived because it was in **Postgres**, not in the pod's memory.
- The event survived because it was in the **outbox**, so any pod can send it.
- The payment result waited in **Kafka** until somebody could read it.
- **The 9.5-second gap** is Kafka waiting to be sure the dead consumer is really gone (`session.timeout.ms: 10000`), then giving its partitions to the
  other pod. With the default of 45 s, the p95 wait was 42 s in an earlier run.

## 3. The gateway notices the broken connections
[`crash-gateway-broken-connections.jsonl`](kubernetes-logs/crash-gateway-broken-connections.jsonl)
```
17:21:09.996  WARN  HttpClientConnect  The connection observed an error   java.net.SocketException: Connection reset
```
Four of these, and still 0 errors for users: the gateway tried again, and the other pod answered. The same test without the retry gave six users a `500`.

## 4. Replacing a version without downtime
[`rollout.txt`](kubernetes-logs/rollout.txt)
```
17:38:42  >>> rolling out a new version
17:38:42  ...-jjjsc ready=0/1 ContainerCreating     new pod; the old one still serves everybody
17:38:51  Startup probe failed: connection refused   normal: it is still starting
17:38:52  Started BookingServiceApplication in 9.1 seconds
17:38:53  Readiness probe failed: statuscode: 503    normal: warming up, "not yet"
17:38:54  Warm-up finished in 2132 ms
17:38:56  ...-jjjsc ready=1/1 Running               only now does it get traffic...
17:38:56  ...-674rs ready=1/1 Terminating           ...and only now is the old one told to stop
17:39:02  Commencing graceful shutdown. Waiting for active requests to complete
17:39:02  Graceful shutdown complete
```
- **"Unhealthy" warnings while starting are expected.** They are the probes doing their job. Worry when they continue.
- Between 17:38:56 and 17:39:02 the old pod keeps serving on purpose (`preStop`, 5 s), while the news spreads that it is leaving.
- The old pod's last status is `Error`, because Java exits with code 143 ("stopped by SIGTERM"). Harmless.

## 5. The autoscaler adds a copy
[`autoscaling.txt`](kubernetes-logs/autoscaling.txt)
```
17:45:42  >>> sale starts
17:45:44  first request reaches the gateway (from its log)
17:45:52  cpu 10%/50%  copies 1                      measurements lag behind reality
17:46:07  SuccessfulRescale: New size: 2; reason: cpu resource utilization (percentage of request) above target
17:46:12  cpu 87%/50%  copies 1
17:46:37  ...-kv4kw ready=1/1 Running                the second copy starts helping
```
**The lesson is in the timing:** 23 s to react plus 30 s to start = 53 s. Most seats of this sale were gone by then. CPU autoscaling suits a
slowly growing load. For an on-sale with a known time, add the copies *beforehand*.

## See it yourself
```
deploy/k8s/cluster.sh up                              # about 2-4 minutes
deploy/k8s/demo.sh crash                              # or: rollout, scale
kubectl config set-context kind-bms --namespace bms && kubectl config use-context kind-bms
kubectl get pods -w                                   # in a second terminal, watch it happen
kubectl get events --sort-by=.lastTimestamp
kubectl logs -l app=booking-service -f --prefix       # logs of all copies, with the pod name in front
docker stop bms-control-plane                         # pause the cluster (docker start resumes it)
```
`kubectl logs` shows only the newest log file of a container. Kubernetes starts a new one every 10 MB, so older lines seem to vanish.
A deleted pod's logs disappear with it. That is why real clusters ship logs to something like Elasticsearch.
