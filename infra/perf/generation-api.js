import http from 'k6/http';
import crypto from 'k6/crypto';
import { Counter } from 'k6/metrics';

const errors = new Counter('invalid_response');
export const options = {
  vus: 8, duration: __ENV.DURATION,
  summaryTrendStats: ['p(95)', 'p(99)'],
  thresholds: { invalid_response: ['count==0'] },
};

export default function () {
  const res = http.get('http://api:8080' + __ENV.ENDPOINT);
  errors.add(res.status === 200 && crypto.sha256(res.body, 'hex') === __ENV.EXPECTED ? 0 : 1);
}

export function handleSummary({ metrics }) {
  const duration = metrics.http_req_duration.values;
  return { stdout: JSON.stringify({
    requests: metrics.http_reqs.values.count, rps: metrics.http_reqs.values.rate,
    p95_ms: duration['p(95)'], p99_ms: duration['p(99)'],
    errors: metrics.invalid_response.values.count,
  }) };
}
