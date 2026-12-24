// Many people refreshing the seat map of one show (a ~0.5 MB response served from a 2 s Redis cache).
import http from 'k6/http';

const BASE = __ENV.GATEWAY_URL || 'http://localhost:8088';
const SHOW_ID = __ENV.SHOW_ID;

export const options = {
  discardResponseBodies: true,
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
  scenarios: {
    browse: {
      executor: 'constant-arrival-rate',
      rate: Number(__ENV.RATE || 100), timeUnit: '1s', duration: __ENV.DURATION || '20s',
      preAllocatedVUs: 100, maxVUs: Number(__ENV.MAX_VUS || 400),
      gracefulStop: '20s',
    },
  },
  thresholds: { http_req_failed: ['rate==0'] },
};

export default function () {
  http.get(`${BASE}/api/bookings/shows/${SHOW_ID}/seats`, { timeout: '15s' });
}
