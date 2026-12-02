import http from 'k6/http';
import { Counter } from 'k6/metrics';

http.setResponseCallback(http.expectedStatuses(200, 429));

const BASE = __ENV.BASE_URL || 'http://localhost:8080';
const RATE = parseInt(__ENV.RATE || '300');

const allowed = new Counter('allowed_200');
const blocked = new Counter('blocked_429');

export const options = {
  scenarios: {
    warmup: {
      executor: 'constant-arrival-rate',
      rate: 100, timeUnit: '1s', duration: '10s',
      preAllocatedVUs: 50, maxVUs: 200,
      exec: 'warmup',
    },
    limited: {
      executor: 'constant-arrival-rate',
      rate: RATE, timeUnit: '1s', duration: '20s',
      preAllocatedVUs: 100, maxVUs: 500,
      startTime: '15s',
      exec: 'limited',
    },
    baseline: {
      executor: 'constant-arrival-rate',
      rate: RATE, timeUnit: '1s', duration: '20s',
      preAllocatedVUs: 100, maxVUs: 500,
      startTime: '45s',
      exec: 'baseline',
    },
  },
  thresholds: {
    'http_req_duration{scenario:limited}': ['p(95)<100000'],
    'http_req_duration{scenario:baseline}': ['p(95)<100000'],
  },
};

function user() {
  return 'user-' + Math.floor(Math.random() * 1000);
}

export function warmup() {
  http.get(BASE + '/test', { headers: { 'X-Client-Id': user() } });
}

export function limited() {
  const r = http.get(BASE + '/test', { headers: { 'X-Client-Id': user() } });
  if (r.status === 200) allowed.add(1);
  else if (r.status === 429) blocked.add(1);
}

export function baseline() {
  http.get(BASE + '/baseline');
}