import http from 'k6/http';
import exec from 'k6/execution';
import { Counter, Trend } from 'k6/metrics';

const api = 'http://api:8080/api/v1';
const run = __ENV.RUN_ID;
const members = 16;
const contention = __ENV.CONTENTION;
if (contention && !['hot', 'spread'].includes(contention)) {
  throw new Error('Unknown contention scenario');
}
if (!__ENV.PERF_MEMBER_PASSWORD || !/^[\w-]{1,80}$/.test(run || '')) {
  throw new Error('Set PERF_MEMBER_PASSWORD and a unique RUN_ID');
}

export const options = {
  scenarios: {
    trade: contention ? {
      executor: 'per-vu-iterations',
      vus: members,
      iterations: Number(__ENV.PAIRS_PER_VU),
      maxDuration: '3m',
    } : {
      executor: 'constant-arrival-rate',
      rate: Number(__ENV.RATE || 40),
      timeUnit: '1s',
      duration: (__ENV.SECONDS_LOAD || '30') + 's',
      preAllocatedVUs: members,
    },
  },
  setupTimeout: '2m',
  summaryTrendStats: ['min', 'max', 'p(95)', 'p(99)'],
  thresholds: { business_errors: ['count==0'], business_requests: ['count>0'] },
};

const requests = new Counter('business_requests');
const errors = new Counter('business_errors');
const latency = new Trend('business_ms', true);
const buy = new Trend('buy_ms', true);
const redeem = new Trend('redeem_ms', true);
const clock = new Trend('business_clock');

export function setup() {
  const sessions = [];
  for (let i = 0; i < members; i++) {
    const id = 1 + (i % 4) + 500 * Math.floor(i / 4);
    const jar = new http.CookieJar();
    const initial = http.get(api + '/csrf', { jar }).json('token');
    const login = http.post(api + '/sessions', JSON.stringify({
      email: `perf${id}@example.test`, password: __ENV.PERF_MEMBER_PASSWORD,
    }), { jar, headers: { 'Content-Type': 'application/json', 'X-CSRF-TOKEN': initial } });
    if (login.status !== 200) throw new Error(`Login failed for user ${id}: ${login.status}`);
    const token = http.get(api + '/csrf', { jar }).json('token');
    const sid = jar.cookiesForURL(api).JSESSIONID?.[0];
    if (!sid || !token || sessions.some(s => s.sid === sid)) throw new Error('Invalid session');
    // seed 140, four plants, one seeded trade per member.
    sessions.push({ token, sid, plantId: contention === 'hot' ? 1 : 1 + (id - 1) % 4 });
  }
  console.log('READY');
  return sessions;
}

function trade(session, side, iteration) {
  const response = http.post(api + '/trades', JSON.stringify({
    plantId: session.plantId, priceVersion: 'v1', quantity: 1, side,
  }), {
    cookies: { JSESSIONID: { value: session.sid, replace: true } },
    headers: {
      'Content-Type': 'application/json',
      'X-CSRF-TOKEN': session.token,
      'Idempotency-Key': `perf-${run}-${iteration}-${side}`,
    },
  });
  let valid = false;
  try {
    const r = response.json();
    valid = response.status === 201 && r.status === 'COMPLETED' &&
      r.tradeId > 0 && r.side === side && r.plantId === session.plantId &&
      r.priceVersion === 'v1' && r.quantity === 1 && r.unitPriceKrw === 10000 &&
      r.amountKrw === 10000 && r.holdingQuantity >= 0 && r.remainingCashKrw >= 0;
  } catch (_) {
    // A malformed response also counts as a failed order.
  }
  requests.add(1);
  errors.add(valid ? 0 : 1);
  latency.add(response.timings.duration);
  (side === 'BUY' ? buy : redeem).add(response.timings.duration);
  return valid;
}

export default function (sessions) {
  clock.add(Date.now());
  const iteration = exec.scenario.iterationInTest;
  const session = sessions[contention ? exec.vu.idInTest - 1 : iteration % members];
  // A dividend may arrive between these orders. Check net balances in MySQL.
  if (trade(session, 'BUY', iteration)) trade(session, 'REDEEM', iteration);
  clock.add(Date.now());
}

export function handleSummary({ metrics }) {
  const times = metrics.business_clock?.values;
  const seconds = times ? (times.max - times.min) / 1000 : 0;
  const count = metrics.business_requests?.values.count ?? 0;
  const failed = metrics.business_errors?.values.count ?? 0;
  const result = {
    seconds, requests: count, errors: failed,
    start_ms: times?.min, end_ms: times?.max,
    dropped: metrics.dropped_iterations?.values.count ?? 0,
    tps: seconds ? (count - failed) / seconds : 0,
    p95: metrics.business_ms?.values['p(95)'], p99: metrics.business_ms?.values['p(99)'],
    buy95: metrics.buy_ms?.values['p(95)'], buy99: metrics.buy_ms?.values['p(99)'],
    redeem95: metrics.redeem_ms?.values['p(95)'], redeem99: metrics.redeem_ms?.values['p(99)'],
  };
  return { stdout: 'RESULT ' + JSON.stringify(result) + '\n' };
}
