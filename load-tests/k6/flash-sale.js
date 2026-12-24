// The "Coldplay on-sale": a stream of distinct users, each trying once to hold 1-4 adjacent
// seats of ONE show. Far more demand than seats, so most requests SHOULD end in a 409.
//
// Arrival-rate executor (an "open" model): new users keep arriving at RATE per second no matter how
// slow the system gets, like a real crowd. With a fixed number of looping users (a "closed" model)
// a slow server would slow the load down too, and hide its own latency (coordinated omission).
import http from 'k6/http';
import { check } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const BASE = __ENV.GATEWAY_URL || 'http://localhost:8088';
const SHOW_ID = Number(__ENV.SHOW_ID);
const SEATS = Number(__ENV.SEATS || 5000);
const RATE = Number(__ENV.RATE || 300);
const DURATION = __ENV.DURATION || '20s';
const HOT_SHARE = 0.5;                       // half of the users want...
const HOT_SEATS = Math.ceil(SEATS * 0.1);    // ...the best 10% of the seats

const held = new Counter('bms_held');
const conflicts = new Counter('bms_conflict');
const rateLimited = new Counter('bms_rate_limited');
const errors = new Counter('bms_error');
// Separate latency per outcome: a blended p95 would mostly describe the (cheaper) rejections.
const heldTime = new Trend('bms_held_duration', true);
const conflictTime = new Trend('bms_conflict_duration', true);

http.setResponseCallback(http.expectedStatuses(200, 201, 409)); // a 409 is a correct answer, not a failure

export const options = {
  discardResponseBodies: true,
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
  scenarios: {
    sale: {
      executor: 'constant-arrival-rate',
      rate: RATE, timeUnit: '1s', duration: DURATION,
      preAllocatedVUs: 200, maxVUs: Number(__ENV.MAX_VUS || 1000),
      gracefulStop: '20s',
    },
  },
  thresholds: { bms_error: ['count==0'] },
};

export default function () {
  const n = 1 + Math.floor(Math.random() * 4);
  const pool = Math.random() < HOT_SHARE ? HOT_SEATS : SEATS;
  const first = Number(__ENV.FIRST_SEAT || 1) + Math.floor(Math.random() * (pool - n + 1));
  const seatIds = Array.from({ length: n }, (_, i) => first + i);
  const user = `load-${SHOW_ID}-${__VU}-${__ITER}`; // a new user every time, so the per-user rate limit stays on but is not hit

  const res = http.post(`${BASE}/api/bookings`, JSON.stringify({ showId: SHOW_ID, seatIds }), {
    headers: { 'Content-Type': 'application/json', 'X-User-Id': user, 'Idempotency-Key': user },
    timeout: '15s',
  });
  // 200 = the gateway retried after a lost connection and got the booking the first attempt had already made.
  if (res.status === 201 || res.status === 200) { held.add(1); heldTime.add(res.timings.duration); }
  else if (res.status === 409) { conflicts.add(1); conflictTime.add(res.timings.duration); }
  else if (res.status === 429) { rateLimited.add(1); }
  else { errors.add(1); }
  check(res, { 'held or 409': (r) => [200, 201, 409].includes(r.status) });
}
