import http from 'k6/http';
import { check, sleep } from 'k6';

export const options = {
  vus: 2,
  duration: '30s',
  thresholds: {
    checks: ['rate==1'],
    http_req_failed: ['rate==0'],
  },
};

export default function () {
  const res = http.get('http://api:8080/api/v1/plants?size=1');
  check(res, { '상품 목록 응답 성공': r => r.status === 200 && Array.isArray(r.json('items')) });
  sleep(0.5);
}
