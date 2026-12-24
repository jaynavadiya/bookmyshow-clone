#!/usr/bin/env bash
# Runs the four services as heap-capped jars for load testing (infra must already be up).
#   load-tests/stack.sh start|stop
# Env: HOLD_STRATEGY (postgres|redis-lua)  PAYMENT_FAILURE_RATE (0.1)  HOLD_TTL (30s)
#      PAYMENT_THREADS (24): parallel charges, max 24 (one per partition)
#      JAR_DIR: directory with <service>.jar files, to test an older build. Default: this repo's build output.
set -euo pipefail
cd "$(dirname "$0")/.."
RUN_DIR=build/load-tests
JAVA="${JAVA25:-/opt/homebrew/opt/openjdk@25/bin/java}"
[ -x "$JAVA" ] || JAVA=java   # not this Mac: use the default Java, which must then be 25
GATEWAY_PORT="${GATEWAY_PORT:-8088}"
mkdir -p "$RUN_DIR"

stop() { # only the processes this script started: pid files, double-checked against the command line
  local f pid
  for f in "$RUN_DIR"/*.pid; do
    [ -e "$f" ] || continue
    pid=$(cat "$f")
    if ps -p "$pid" -o command= 2>/dev/null | grep -q -- "-Dbms.loadtest"; then
      kill "$pid"
      for _ in $(seq 1 75); do kill -0 "$pid" 2>/dev/null || break; sleep 0.2; done
      kill -9 "$pid" 2>/dev/null && echo "$f: did not stop within 15 s, killed" >&2
    fi
    rm "$f"
  done
}

launch() { # service port heap args...
  local svc=$1 port=$2 heap=$3 jar; shift 3
  jar="services/$svc/build/libs/$svc-0.0.1-SNAPSHOT.jar"
  [ -n "${JAR_DIR:-}" ] && jar="$JAR_DIR/$svc.jar"
  # Run the jar extracted, not packed: with virtual threads, class loading through Boot's nested-jar
  # loader deadlocked booking-service once in a cold-start spike (docs/load-test-results.md).
  rm -rf "$RUN_DIR/app/$svc"
  "$JAVA" -Djarmode=tools -jar "$jar" extract --destination "$RUN_DIR/app/$svc" >/dev/null
  jar=$(ls "$RUN_DIR/app/$svc"/*.jar)
  if lsof -nP -iTCP:"$port" -sTCP:LISTEN >/dev/null; then echo "port $port is already in use" >&2; exit 1; fi
  # A new file, not a truncated one, so Filebeat cannot mistake it for the previous run's.
  rm -f "$RUN_DIR/$svc.log"
  "$JAVA" -Dbms.loadtest -Xmx"$heap" -jar "$jar" --server.port="$port" "$@" >"$RUN_DIR/$svc.log" 2>&1 &
  echo $! >"$RUN_DIR/$svc.pid"
}

wait_ready() { # service port
  for _ in $(seq 1 120); do
    curl -fsS "http://localhost:$2/actuator/health/readiness" >/dev/null 2>&1 && return
    sleep 0.5
  done
  echo "$1 did not become ready, see $RUN_DIR/$1.log" >&2; exit 1
}

# Docker Desktop does not tell a container that a Mac file has grown while a process keeps it open, so
# Filebeat would see new lines only after the services stop. Touching the files refreshes its view.
# Ends by itself when the gateway stops.
keep_logs_visible() {
  local pid; pid=$(cat "$RUN_DIR/api-gateway.pid")
  while kill -0 "$pid" 2>/dev/null; do
    touch -c "$RUN_DIR"/api-gateway.log "$RUN_DIR"/*-service.log
    sleep 2
  done
}

case "${1:-}" in
  start)
    stop
    launch catalog-service 8081 192m
    launch booking-service 8082 384m --bms.booking.hold-ttl="${HOLD_TTL:-30s}" --bms.booking.hold-strategy="${HOLD_STRATEGY:-postgres}"
    launch payment-service 8083 192m --bms.payment.failure-rate="${PAYMENT_FAILURE_RATE:-0.1}" --bms.payment.consumer-threads="${PAYMENT_THREADS:-24}"
    launch api-gateway "$GATEWAY_PORT" 256m
    wait_ready catalog-service 8081; wait_ready booking-service 8082
    wait_ready payment-service 8083; wait_ready api-gateway "$GATEWAY_PORT"
    keep_logs_visible </dev/null >/dev/null 2>&1 &
    echo "stack ready (gateway :$GATEWAY_PORT, hold strategy ${HOLD_STRATEGY:-postgres})" ;;
  stop) stop ;;
  *) echo "usage: $0 start|stop" >&2; exit 2 ;;
esac
