import http from 'k6/http';
import crypto from 'k6/crypto';
import { Trend, Counter } from 'k6/metrics';

const latency = new Trend('read_ms', true);
const errors = new Counter('mismatch');
const url = 'http://api:8080/api/v1/plants' + __ENV.QUERY;
export const options = {
  vus: 4, iterations: 120, summaryTrendStats: ['p(95)'],
  thresholds: { mismatch: ['count==0'] },
};

export function setup() {
  let sample;
  for (let n = 0; n < 10; n++) {
    sample = http.get(url);
    if (sample.status !== 200) throw new Error('HTTP ' + sample.status);
  }
  const response = sample.json();
  const items = response.items || [response];
  if (!items.length || !items.every(x => x.unitPriceKrw === 10000 &&
      x.expectedAnnualDividendYieldPct === (600 + x.plantId % 70) / 100)) {
    throw new Error('Unexpected latest dividend or price: ' + JSON.stringify(items[0]));
  }
  const digest = crypto.sha256(sample.body, 'hex');
  console.log('DIGEST=' + digest);
  return digest;
}

export default function(digest) {
  const res = http.get(url);
  latency.add(res.timings.duration);
  errors.add(res.status === 200 && crypto.sha256(res.body, 'hex') === digest ? 0 : 1);
}

export function handleSummary({ metrics }) {
  return {stdout: JSON.stringify({p95_ms: metrics.read_ms?.values['p(95)'],
                                errors: metrics.mismatch?.values.count})};
}
