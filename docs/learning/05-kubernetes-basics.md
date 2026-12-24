# 05 — Kubernetes from zero

Code: `deploy/k8s/`, `deploy/docker/Dockerfile`, `WarmUp.java`. Decision: ADR 0011. Real output: `docs/kubernetes-logs.md`.

## 1. The one idea: desired state
With `stack.sh` you give **orders**: start this, start that. If something dies, nobody notices.
With Kubernetes you describe a **desired state** in YAML: "one copy of booking-service, this image, this much memory".
Controllers compare that with reality, forever, and fix the difference. A crashed pod is simply a difference to fix.

`kubectl apply -f file.yaml` does not start anything. It saves your wish, and the controllers do the rest.

## 2. The parts
| Part | What it does | Ours |
|---|---|---|
| **Cluster / node** | The machines | one node, itself a Docker container (`kind`) |
| **Pod** | One running copy: container + IP address. Disposable: replaced, never repaired | `booking-service-7d9f...` |
| **Deployment** | "Keep N identical pods", and replaces them gradually on updates | the 4 services, Redis |
| **StatefulSet** | Like a Deployment, but each pod keeps its name and disk | Postgres, Kafka |
| **Service** | A stable name and address in front of pods that come and go | `http://booking-service:8082` |
| **ConfigMap / Secret** | Settings / passwords given to pods | `bms-config`, `booking-service-db` |
| **Namespace** | A folder for related objects | `bms` |
| **HPA** | Changes N according to CPU use | `booking-hpa.yaml` |

A Secret is only base64-encoded, **not encrypted**. Real clusters add encryption or an external secret store.

## 3. What happens on `kubectl apply`
1. The **API server** checks the YAML and stores it in **etcd**, the cluster's database.
2. The Deployment controller sees "wanted 1, have 0" and creates a pod (through a ReplicaSet).
3. The **scheduler** picks a node with enough unreserved memory and CPU.
4. That node's **kubelet** starts the container and runs the probes.
5. Once the pod is ready, it is added to the Service and gets traffic.

## 4. Three probes, three questions
| Probe | Question | If it fails |
|---|---|---|
| startup | Has it finished starting? | wait; restart only after 3 minutes |
| readiness | May it get traffic *now*? | removed from the Service, keeps running |
| liveness | Is it broken beyond repair? | restarted |

**Classic mistake:** checking the database in the *liveness* probe. Postgres is slow for a minute, Kubernetes restarts all your healthy services,
and a hiccup becomes an outage. Our liveness probe only asks "does this process still answer?".

## 5. Requests and limits
- **Request** = reserved. The scheduler uses it to decide what fits, and the autoscaler measures CPU against it.
- **Limit** = the ceiling. Above the CPU limit you are slowed down. Above the memory limit you are **killed** (`OOMKilled`).

**For Java:** the heap (`-Xmx`) is only part of the memory. Threads, classes and buffers come on top, so booking-service has a 224 MB heap and a
640 MB limit. The CPU limit also decides how many processors Java *thinks* it has, and so how many carrier threads virtual threads get.

## 6. Updating without downtime
We set `maxSurge: 1, maxUnavailable: 0`: start a new pod, wait until it is ready, then stop an old one.
Stopping has its own trap, because two things happen **at the same time**:
- the pod is told to stop (`SIGTERM`), and
- it is removed from the Service, which takes a moment to reach everyone.

Without care, requests still arrive at a server that has already closed. So:
1. `preStop: sleep 5` keeps serving while the removal spreads.
2. Spring then refuses new requests and finishes the current ones (graceful shutdown).
3. `terminationGracePeriodSeconds: 45` gives both enough time. After that comes `SIGKILL`.

Starting has a trap too: a fresh JVM is slow. `WarmUp` sends itself 200 requests before the pod reports ready.

## 7. Three things that surprised us
1. **A new copy may get no traffic.** A Service balances *connections*, not requests. A gateway that keeps its connections open keeps talking to the
   old pods. Ours now closes them after 10 s (`httpclient.pool.max-life-time`).
2. **Kafka does not know what Kubernetes knows.** Kubernetes sees a crash within a second. Kafka waits for `session.timeout.ms` (45 s by default)
   before it gives the dead pod's partitions away.
3. **Autoscaling is slow.** Measure, decide, start a JVM, warm up: 53 s for us. Good for a growing load, useless for a sale that starts on the second.

## 8. Running safely (and on OpenShift)
Containers run as a normal user, with a read-only file system except `/tmp`. OpenShift goes further and picks a **random user id**, so an image must
not depend on a particular one. The `bms` namespace enforces the `restricted` standard, so a violation is refused here already.

## 9. Commands to know
```
kubectl config set-context kind-bms --namespace bms     # once: no more "-n bms"
kubectl get pods                       # what runs, how often it restarted
kubectl describe pod <name>            # settings + events: the first stop when it will not start
kubectl logs <pod> [-f] [--previous]   # --previous = the container before the last restart
kubectl get events --sort-by=.lastTimestamp
kubectl top pods                       # real CPU and memory
kubectl exec -it postgres-0 -- psql -U postgres -d bms
kubectl rollout status|undo deployment/booking-service
kubectl kustomize deploy/k8s/kind      # the final YAML, without applying it
```

| Status | Usually means |
|---|---|
| `Pending` | no node has enough unreserved memory or CPU |
| `ImagePullBackOff` | the image name is wrong, or it was not loaded into kind |
| `CrashLoopBackOff` | it starts and dies repeatedly: `kubectl logs --previous` |
| `Running` but `0/1` | started, but not ready: check the readiness probe |

## Interview questions
1. *Deployment vs StatefulSet?* Interchangeable copies versus copies with their own name and disk.
2. *Readiness vs liveness?* "Do not send me traffic" versus "restart me".
3. *How do you deploy without downtime?* Surge, readiness, preStop delay, graceful shutdown. Leaving out any one loses requests.
4. *A pod is `OOMKilled`, but the heap looks fine?* The limit covers all memory of the process, not only the heap.
5. *Why did the autoscaler not add a pod?* No CPU request set, no metrics-server, or the new pod is `Pending` for lack of memory.
6. *Does scaling booking-service risk selling a seat twice?* No. Copies share no state: Postgres decides, whichever pod asks.
7. *Can you scale the consumers forever?* No. Kafka gives a partition to one consumer per group, so partitions are the ceiling.
8. *You added pods but the load did not spread. Why?* Long-lived connections: balancing happens when a connection is opened.
9. *Would autoscaling save a flash sale?* No, it reacts too late. Scale before the known start time.
10. *Kustomize vs Helm?* Patches on plain YAML versus templates with packaging. We deploy one app, so plain YAML is easier to read.
