#!/usr/bin/env bash
# Shows Kubernetes doing its job during a ticket sale. Each demo ends with the "no seat sold twice" checks.
#   deploy/k8s/demo.sh crash     kill one of two booking-service copies mid-sale
#   deploy/k8s/demo.sh rollout   replace booking-service with a new version mid-sale
#   deploy/k8s/demo.sh scale     let the autoscaler add a copy under load
# Needs: cluster.sh up, k6, jq. Env: RATE (requests/s; low by default: this shows recovery, not speed), DURATION. Output also goes to build/k8s-demo/<demo>/.
set -euo pipefail
cd "$(dirname "$0")/../.."
DEMO=${1:?usage: demo.sh crash|rollout|scale}
OUT=build/k8s-demo/$DEMO; rm -rf "$OUT"; mkdir -p "$OUT" build/load-tests
KUBECTL="kubectl --context kind-bms -n bms"
k() { $KUBECTL "$@"; }
export PSQL_EXEC="$KUBECTL exec -i postgres-0 --"
now() { date -u +%H:%M:%S; }
say() { echo "$(now)  >>> $*" | tee -a "$OUT/timeline.txt"; }

watch_pods() { # one streaming kubectl; polling every second cost real CPU on this laptop
  k get pods -l app=booking-service --no-headers -w 2>/dev/null \
    | while read -r name ready status restarts _; do echo "$(now)  $name ready=$ready $status restarts=$restarts" | tee -a "$OUT/timeline.txt"; done
}
copies() { k scale deployment/booking-service --replicas="$1" >/dev/null; k rollout status deployment/booking-service --timeout=180s >/dev/null; }
sale() { load-tests/run.sh flash-sale "k8s-$DEMO" >"$OUT/load-test.txt" 2>&1 & SALE=$!; }

case $DEMO in
  crash)   COPIES=2 RATE=${RATE:-80}  DURATION=${DURATION:-40s} ;;
  rollout) COPIES=1 RATE=${RATE:-80}  DURATION=${DURATION:-60s} ;;
  scale)   COPIES=1 RATE=${RATE:-150} DURATION=${DURATION:-90s} ;;
  *) echo "unknown demo $DEMO" >&2; exit 2 ;;
esac
export RATE DURATION
k delete hpa booking-service --ignore-not-found >/dev/null
copies "$COPIES"
RATE=50 DURATION=15s load-tests/run.sh flash-sale k8s-warmup >/dev/null 2>&1 || true
SINCE=$(date -u +%Y-%m-%dT%H:%M:%SZ)
watch_pods & WATCH=$!; disown   # disown: no "Terminated" message when we stop it
trap 'pkill -P $WATCH 2>/dev/null; kill $WATCH 2>/dev/null; k delete hpa booking-service --ignore-not-found >/dev/null' EXIT

case $DEMO in
  crash)
    sale; sleep 15
    POD=$(k get pods -l app=booking-service -o jsonpath='{.items[0].metadata.name}')
    CONTAINER=$(k get pod "$POD" -o jsonpath='{.status.containerStatuses[0].containerID}')
    say "killing $POD without warning (like a crash)"
    # kill -9 on the Java process, from the node: no preStop, no graceful shutdown, exactly like a real crash.
    PID=$(docker exec bms-control-plane crictl inspect -o go-template --template '{{.info.pid}}' "${CONTAINER#containerd://}")
    docker exec bms-control-plane kill -9 "$PID" ;;
  rollout)
    # A deleted pod takes its logs with it, so record the old one's goodbye while it is still there.
    k logs -f --tail=0 "$(k get pods -l app=booking-service -o jsonpath='{.items[0].metadata.name}')" >"$OUT/old-pod.log" 2>/dev/null & disown
    sale; sleep 10
    say "rolling out a new version (same code, new pod template)"
    k rollout restart deployment/booking-service >/dev/null
    k rollout status deployment/booking-service --timeout=180s | tee -a "$OUT/timeline.txt"; say "rollout finished" ;;
  scale)
    say "waiting for the CPU to calm down after the warm-up"   # or the autoscaler would react to that
    for _ in $(seq 1 40); do
      CPU=$(k top pods -l app=booking-service --no-headers | awk '{print $2+0}'); [ "${CPU:-999}" -lt 100 ] && break; sleep 5
    done
    sleep 15   # one more metrics interval, so the autoscaler starts from a quiet value
    k apply -f deploy/k8s/kind/booking-hpa.yaml >/dev/null
    say "autoscaler on: 1-2 copies, target 50% of requested CPU"; sleep 20
    say "sale starts"; sale
    while kill -0 $SALE 2>/dev/null; do
      echo "$(now)  $(k get hpa booking-service --no-headers | awk '{print "cpu " $4, "copies " $(NF-1)}')" | tee -a "$OUT/hpa.txt"
      sleep 10
    done ;;
esac
RESULT=0; wait $SALE || RESULT=$?
sleep 5
cat "$OUT/load-test.txt"
k get events --sort-by=.lastTimestamp -o json | jq -r --arg since "$SINCE" '.items[]
  | select((.lastTimestamp // .eventTime // "") >= $since)
  | [(.lastTimestamp // .eventTime)[11:19], .type, .reason, .involvedObject.name, .message] | @tsv' >"$OUT/events.txt"
k logs -l app=booking-service --prefix --tail=-1 --since-time="$SINCE" >"$OUT/booking-service.log" 2>/dev/null || true
k logs -l app=booking-service --prefix --tail=30 --previous >"$OUT/booking-service-previous.log" 2>/dev/null || true
k logs -l app=api-gateway --tail=-1 --since-time="$SINCE" >"$OUT/api-gateway.log"
k top pods >"$OUT/top.txt" 2>/dev/null || true
echo; echo "timeline, events and logs: $OUT"
exit $RESULT
