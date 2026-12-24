#!/usr/bin/env bash
# End-to-end demo of the booking saga through the API gateway:
#   hold seats -> BookingRequested -> payment -> PaymentSucceeded/Failed -> CONFIRMED/CANCELLED
# then a second user trying the same seats. Needs: curl and (jq or python3).
#
# Env: GATEWAY_URL (http://localhost:8080)   CATALOG_URL (http://localhost:8081, shows are created on catalog directly)
#      VENUE_ID (1)  SECTION_IDS ("1 2 3 4 5", the seeded venue's sections)  SEAT_COUNT (2)
set -euo pipefail

GATEWAY_URL="${GATEWAY_URL:-http://localhost:8080}"
CATALOG_URL="${CATALOG_URL:-http://localhost:8081}"
VENUE_ID="${VENUE_ID:-1}"
SECTION_IDS="${SECTION_IDS:-1 2 3 4 5}"
SEAT_COUNT="${SEAT_COUNT:-2}"

command -v curl >/dev/null || { echo "curl is required" >&2; exit 1; }
if command -v jq >/dev/null; then JSON=jq; elif command -v python3 >/dev/null; then JSON=python3; else
  echo "jq or python3 is required" >&2; exit 1; fi

# json_field <name>: prints a top-level field of the JSON on stdin.
json_field() {
  if [ "$JSON" = jq ]; then jq -r ".$1"; else python3 -c "import sys,json; print(json.load(sys.stdin)['$1'])"; fi
}
# first_event_id / first_available_seats: read the JSON on stdin.
first_event_id() {
  if [ "$JSON" = jq ]; then jq -r '.[0].id'; else python3 -c "import sys,json; print(json.load(sys.stdin)[0]['id'])"; fi
}
first_available_seats() { # $1 = how many; prints a comma-separated id list
  if [ "$JSON" = jq ]; then
    jq -r --argjson n "$1" '[.[] | select(.status=="AVAILABLE") | .seatId] | .[:$n] | map(tostring) | join(",")'
  else
    python3 -c "import sys,json; print(','.join([str(s['seatId']) for s in json.load(sys.stdin) if s['status']=='AVAILABLE'][:$1]))"
  fi
}
iso_in_days() { date -u -d "+$1 days" +%Y-%m-%dT%H:%M:%SZ 2>/dev/null || date -u -v+"$1"d +%Y-%m-%dT%H:%M:%SZ; }
step() { printf '\n== %s\n' "$*"; }

step "Scheduling a show on catalog ($CATALOG_URL)"
EVENT_ID=$(curl -fsS "$CATALOG_URL/api/catalog/events" | first_event_id)
PRICES=""
for s in $SECTION_IDS; do PRICES="${PRICES:+$PRICES,}\"$s\":100.00"; done
SHOW_ID=$(curl -fsS -X POST "$CATALOG_URL/api/catalog/shows" -H 'Content-Type: application/json' \
  -d "{\"eventId\":$EVENT_ID,\"venueId\":$VENUE_ID,\"startsAt\":\"$(iso_in_days 7)\",\"sectionPrices\":{$PRICES}}" | json_field id)
echo "show $SHOW_ID"

step "Waiting for booking-service to build the seat inventory (ShowScheduled event)"
SEATS=""
for _ in $(seq 1 60); do
  SEATS=$(curl -fsS "$GATEWAY_URL/api/bookings/shows/$SHOW_ID/seats" 2>/dev/null | first_available_seats "$SEAT_COUNT" || true)
  [ -n "$SEATS" ] && break
  sleep 1
done
[ -n "$SEATS" ] || { echo "inventory never appeared" >&2; exit 1; }
echo "will book seats: $SEATS"

HEADERS=$(mktemp); trap 'rm -f "$HEADERS"' EXIT
hold() { # $1 = user; prints "<body> <http status>", response headers go to $HEADERS
  curl -sS -D "$HEADERS" -w ' %{http_code}' -X POST "$GATEWAY_URL/api/bookings" -H 'Content-Type: application/json' \
    -H "X-User-Id: $1" -H "Idempotency-Key: demo-$1-$SHOW_ID-$RANDOM" \
    -d "{\"showId\":$SHOW_ID,\"seatIds\":[$SEATS]}"
}

step "alice holds the seats (through the gateway)"
OUT=$(hold alice); CODE=${OUT##* }; BODY=${OUT% *}
echo "HTTP $CODE  $BODY"
[ "$CODE" = 201 ] || { echo "expected 201" >&2; exit 1; }
BOOKING_ID=$(printf '%s' "$BODY" | json_field bookingId)
TRACE_ID=$(tr -d '\r' < "$HEADERS" | awk 'tolower($1)=="x-trace-id:"{print $2}')
echo "trace id $TRACE_ID"

step "Polling booking $BOOKING_ID until payment decides"
STATUS=PENDING
for _ in $(seq 1 60); do
  STATUS=$(curl -fsS "$GATEWAY_URL/api/bookings/$BOOKING_ID" -H 'X-User-Id: alice' | json_field status)
  [ "$STATUS" != PENDING ] && break
  sleep 0.5
done
echo "booking status: $STATUS"

step "Payment record"
curl -fsS "$GATEWAY_URL/api/payments/by-booking/$BOOKING_ID"; echo

step "bob tries the same seats"
OUT=$(hold bob); echo "HTTP ${OUT##* }  ${OUT% *}"
case "$STATUS" in
  CONFIRMED) echo "(expected 409: the seats are BOOKED)" ;;
  CANCELLED) echo "(expected 201: payment failed, so the seats were released and bob got them)" ;;
esac

step "Follow this booking in Kibana (if the observability profile is running)"
echo "http://localhost:5601 > Discover > open \"Booking journey\" > search:  traceId : \"$TRACE_ID\" or bookingId : \"$BOOKING_ID\""
