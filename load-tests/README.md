# Load tests

Needs k6, jq, JDK 25 and the local infra. Kafka UI is not needed; leaving it out saves ~380 MB.

```
docker compose -f deploy/compose/docker-compose.yml up -d --wait postgres redis kafka
./gradlew bootJar
load-tests/stack.sh start                                  # 4 services, gateway on 8088
RATE=300 DURATION=10s load-tests/run.sh flash-sale warmup  # a cold JVM is slow: throw this one away
RATE=800 DURATION=15s load-tests/run.sh flash-sale
RATE=400 DURATION=10s load-tests/run.sh browse
load-tests/stack.sh stop
```

Variants (set when starting the stack):
```
HOLD_STRATEGY=redis-lua load-tests/stack.sh start          # ADR 0008
PAYMENT_FAILURE_RATE=0.5 load-tests/stack.sh start
PAYMENT_THREADS=6 load-tests/stack.sh start                # the Phase 1 bottleneck
```

| File | What it does |
|---|---|
| `stack.sh` | Starts/stops the services as heap-capped, extracted jars (~1 GB heap in total). Logs in `build/load-tests/` |
| `run.sh` | Creates a fresh show, runs k6, waits for the saga to settle, checks the invariants. Fails if any is violated |
| `invariants.sql` | The 8 correctness checks for one show |
| `k6/*.js` | The scenarios |

**Reading the output:** a 409 is a correct answer (seat taken), not an error. "Not sent" means k6 ran out of users
because responses were too slow: the system is past its limit. Compare variants by alternating them
(A, B, B, A), never one after the other, because this machine drifts. Never run two tests at once.
