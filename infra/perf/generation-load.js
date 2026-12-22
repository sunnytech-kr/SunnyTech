import http from 'k6/http';
import crypto from 'k6/crypto';
import { Counter } from 'k6/metrics';

const expected = JSON.parse(__ENV.HASHES);
const errors = new Counter('invalid_response');
const changed = new Counter('corrected_response');
export const options = {
  vus: Number(__ENV.VUS), duration: __ENV.DURATION,
  summaryTrendStats: ['p(95)', 'p(99)'],
  thresholds: { invalid_response: ['count==0'] },
};

export default function () {
  const i = (__VU + __ITER) % 2;
  const kind = i ? 'MONTHLY' : 'DAILY';
  const response = http.get('http://api:8080' + __ENV.BASE + kind, { timeout: '10s' });
  const version = response.status === 200 ?
    expected[i].indexOf(crypto.sha256(response.body, 'hex')) : -1;
  errors.add(version < 0 ? 1 : 0);
  changed.add(version === 1 ? 1 : 0);
}

export function handleSummary({ metrics }) {
  const duration = metrics.http_req_duration.values;
  return { stdout: JSON.stringify({
    requests: metrics.http_reqs.values.count, rps: metrics.http_reqs.values.rate,
    p95_ms: duration['p(95)'], p99_ms: duration['p(99)'],
    errors: metrics.invalid_response.values.count,
    corrected: metrics.corrected_response.values.count,
  }) };
}
