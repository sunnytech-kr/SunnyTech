import http from 'k6/http';
import { sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const api = 'http://api:8080/api/v1';
const scenario = __ENV.CASE;
const vus = Number(__ENV.VUS || 5);
const run = __ENV.RUN_ID;
if (!['plants', 'generation', 'trade'].includes(scenario)) {
  throw new Error('CASE must be plants, generation or trade');
}
if (scenario === 'trade' && (!__ENV.PERF_MEMBER_PASSWORD || !/^[\w-]{1,80}$/.test(run || ''))) {
  throw new Error('Trade runs require PERF_MEMBER_PASSWORD and a unique RUN_ID');
}

export const options = {
  vus,
  duration: __ENV.DURATION || '10s',
  setupTimeout: '2m',
  summaryTrendStats: ['min', 'max', 'p(95)', 'p(99)'],
  thresholds: { business_errors: ['count==0'], business_requests: ['count>0'] },
};

const requests = new Counter('business_requests');
const errors = new Counter('business_errors');
const duration = new Trend('business_ms', true);
const clock = new Trend('business_clock');

// Setup runs before the VU clock starts. Each user needs a separate session
// and a fresh CSRF token after Spring Security rotates the session ID.
export function setup() {
  if (scenario !== 'trade') return [];
  const sessions = [];
  for (let id = 1; id <= vus; id++) {
    const jar = new http.CookieJar();
    const initial = http.get(api + '/csrf', { jar }).json('token');
    const login = http.post(api + '/sessions', JSON.stringify({
      email: `perf${id}@example.test`, password: __ENV.PERF_MEMBER_PASSWORD,
    }), { jar, headers: { 'Content-Type': 'application/json', 'X-CSRF-TOKEN': initial } });
    if (login.status !== 200) throw new Error(`Login failed for VU ${id}: ${login.status}`);
    const token = http.get(api + '/csrf', { jar }).json('token');
    const sid = jar.cookiesForURL(api).JSESSIONID?.[0];
    if (!sid || !token || sessions.some(s => s.sid === sid)) throw new Error('Missing or reused session');
    sessions.push({ token, sid });
  }
  return sessions;
}

let logged = false;
function measure(res, expected, validate) {
  clock.add(Date.now());
  let body;
  let valid = false;
  try {
    body = res.json();
    valid = res.status === expected && validate(body);
  } catch (_) {
    // Count invalid JSON and malformed receipts as failed requests.
  }
  requests.add(1);
  errors.add(valid ? 0 : 1);
  duration.add(res.timings.duration);
  if (!valid) {
    if (!logged) console.error(`VU ${__VU}: expected ${expected}, got ${res.status}`);
    logged = true;
    sleep(0.2);
  }
  return valid ? body : null;
}

function order(session, side, buy) {
  const res = http.post(api + '/trades', JSON.stringify({
    plantId: 1, priceVersion: 'v1', quantity: 1, side,
  }), {
    cookies: { JSESSIONID: { value: session.sid, replace: true } },
    headers: {
      'Content-Type': 'application/json',
      'X-CSRF-TOKEN': session.token,
      'Idempotency-Key': `perf-${run}-${__VU}-${__ITER}-${side}`,
    },
  });
  // HTTP 200 denotes a replay, not a new execution.
  return measure(res, 201, r =>
    r.status === 'COMPLETED' && r.tradeId > 0 && r.side === side &&
    r.plantId === 1 && r.priceVersion === 'v1' && r.quantity === 1 &&
    r.unitPriceKrw === 10000 && r.amountKrw === 10000 &&
    r.holdingQuantity >= 0 && r.remainingCashKrw >= 0 &&
    (!buy || (r.tradeId !== buy.tradeId && r.holdingQuantity === buy.holdingQuantity - 1 &&
              r.remainingCashKrw === buy.remainingCashKrw + r.amountKrw)));
}

export default function (sessions) {
  clock.add(Date.now());
  if (scenario === 'plants') {
    measure(http.get(api + '/plants?size=20'), 200, r =>
      r.totalElements > 0 && r.items.length === Math.min(20, r.totalElements));
  } else if (scenario === 'generation') {
    measure(http.get(api + '/plants/1/generation?from=2025-01-01&to=2026-01-01&granularity=MONTHLY'),
      200, r => r.plantId === 1 && r.dataStatus === 'COMPLETE' && r.items.length === 12 &&
        r.items.every(item => item.dataStatus === 'COMPLETE' && item.generationKwh > 0));
  } else {
    const session = sessions[__VU - 1];
    const buy = order(session, 'BUY');
    if (buy) order(session, 'REDEEM', buy);
  }
}

export function handleSummary(data) {
  const metrics = data.metrics;
  const times = metrics.business_clock?.values;
  const result = {
    seconds: times ? (times.max - times.min) / 1000 : 0,
    requests: metrics.business_requests?.values.count ?? 0,
    errors: metrics.business_errors?.values.count ?? 0,
    p95: metrics.business_ms?.values['p(95)'] ?? null,
    p99: metrics.business_ms?.values['p(99)'] ?? null,
    iterations: metrics.iterations?.values.count ?? 0,
  };
  return { stdout: 'RESULT ' + JSON.stringify(result) + '\n' };
}
