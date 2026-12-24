#!/usr/bin/env bash
# One load-test run on a FRESH show, then the correctness check. Needs: stack.sh start, k6, jq.
#   RATE=300 DURATION=20s load-tests/run.sh flash-sale|browse [label]
# Exit code is non-zero if an invariant is violated (whatever the latency numbers say).
set -euo pipefail
cd "$(dirname "$0")/.."
SCENARIO=${1:?usage: run.sh flash-sale|browse [label]}
LABEL=${2:-$SCENARIO}
export GATEWAY_URL="${GATEWAY_URL:-http://localhost:${GATEWAY_PORT:-8088}}"
OUT="build/load-tests/$(date +%H%M%S)-$LABEL.json"
# How to reach Postgres; deploy/k8s/demo.sh points this at the pod in the cluster instead.
PSQL_EXEC="${PSQL_EXEC:-docker exec -i bms-postgres-1}"
psql_() { $PSQL_EXEC psql -U postgres -d bms -At -F '|' "$@"; }

EVENT_ID=$(curl -fsS "$GATEWAY_URL/api/catalog/events" | jq '.[0].id')
STARTS_AT=$(jq -nr 'now + 604800 | todate')
SHOW_ID=$(curl -fsS -X POST "$GATEWAY_URL/api/catalog/shows" -H 'Content-Type: application/json' -d "{
  \"eventId\":$EVENT_ID,\"venueId\":1,\"startsAt\":\"$STARTS_AT\",
  \"sectionPrices\":{\"1\":100,\"2\":100,\"3\":100,\"4\":100,\"5\":100}}" | jq .id)
for _ in $(seq 1 120); do
  read -r SEATS FIRST_SEAT < <(psql_ -F ' ' -c "SELECT count(*), coalesce(min(seat_id),0) FROM booking.show_seat WHERE show_id=$SHOW_ID")
  [ "$SEATS" -gt 0 ] && break
  sleep 0.5
done
[ "$SEATS" -gt 0 ] || { echo "inventory never appeared" >&2; exit 1; }
export SHOW_ID SEATS FIRST_SEAT

echo "== $LABEL: show $SHOW_ID, $SEATS seats, ${RATE:-default} req/s for ${DURATION:-20s}"
K6_EXIT=0
k6 run --quiet --no-color --summary-export "$OUT" "load-tests/k6/$SCENARIO.js" >"${OUT%.json}.log" 2>&1 || K6_EXIT=$?
jq -r '.metrics
  | def ms(k): if .[k] then "p50 \(.[k].med|round)  p95 \(.[k]["p(95)"]|round)  p99 \(.[k]["p(99)"]|round)  max \(.[k].max|round) ms" else "-" end;
  "requests   \(.http_reqs.count) (\(.http_reqs.rate|round)/s)   not sent (k6 or system saturated): \(.dropped_iterations.count // 0)",
  "all        " + ms("http_req_duration"),
  (if .bms_held or .bms_conflict or .bms_error then
    "held       \(.bms_held.count // 0)   " + ms("bms_held_duration"),
    "409        \(.bms_conflict.count // 0)   " + ms("bms_conflict_duration"),
    "429        \(.bms_rate_limited.count // 0)     errors \(.bms_error.count // 0)" else empty end)' "$OUT"
[ "$K6_EXIT" = 0 ] || echo "k6 thresholds failed (exit $K6_EXIT), see ${OUT%.json}.log"

[ "$SCENARIO" = flash-sale ] || exit "$K6_EXIT"

# The saga is asynchronous: wait until payments, expiries and refunds have settled before judging.
for _ in $(seq 1 "${DRAIN_TIMEOUT:-120}"); do
  [ "$(psql_ -v show="$SHOW_ID" < load-tests/invariants.sql | awk -F'|' '$1=="eventually"{n+=$3} END{print n+0}')" = 0 ] && break
  sleep 1
done
psql_ -F '  ' -c "
  SELECT rpad(status || coalesce('/' || cancel_reason, ''), 26), count(*),
         'saga p50 ' || round((percentile_cont(0.5) WITHIN GROUP (ORDER BY extract(epoch FROM updated_at - created_at)))::numeric, 1) || 's',
         'p95 ' || round((percentile_cont(0.95) WITHIN GROUP (ORDER BY extract(epoch FROM updated_at - created_at)))::numeric, 1) || 's'
  FROM booking.booking WHERE show_id = $SHOW_ID GROUP BY status, cancel_reason ORDER BY 1"
RESULT=$(psql_ -v show="$SHOW_ID" < load-tests/invariants.sql)
if echo "$RESULT" | awk -F'|' '$3>0{bad=1} END{exit !bad}'; then
  echo "INVARIANTS VIOLATED:"; echo "$RESULT" | awk -F'|' '$3>0{print "  " $2 ": " $3}'; exit 1
fi
echo "invariants OK ($(echo "$RESULT" | wc -l | tr -d ' ') checks, 0 violations)"
exit "$K6_EXIT"
