import http from 'k6/http';
import { check, fail } from 'k6';
import exec from 'k6/execution';

export const BASE_URL = __ENV.BASE_URL || fail('BASE_URL을 지정해야 합니다');
export const CENTER = { lat: 37.5445, lng: 127.0557 };

const RATE = Number(__ENV.RATE || 5);
const LOGIN = __ENV.LOGIN === '1';
const VU_ACCOUNTS = 20;

export function scenario(rate = RATE) {
  if (__ENV.SMOKE === '1') {
    return { executor: 'constant-vus', vus: 1, duration: __ENV.DURATION || '1m' };
  }
  return {
    executor: 'constant-arrival-rate',
    rate,
    timeUnit: '1s',
    duration: __ENV.DURATION || '5m',
    preAllocatedVUs: Math.max(20, rate * 2),
    maxVUs: Math.max(100, rate * 10),
  };
}

// 조회 지연 SLO와 실패율. 로그인 준비 요청은 판정에서 제외한다.
export const options = {
  scenarios: { target: scenario() },
  thresholds: {
    'http_req_duration{kind:target}': ['p(95)<500', 'p(99)<1000'],
    'http_req_failed{kind:target}': ['rate<0.005'],
    dropped_iterations: ['count<1'],
    checks: ['rate>0.995'],
  },
  summaryTrendStats: ['avg', 'med', 'p(95)', 'p(99)', 'max'],
};

export function login() {
  if (!LOGIN) return { tokens: [] };

  const password = __ENV.VU_PASSWORD || fail('LOGIN=1이면 VU_PASSWORD를 지정해야 합니다');
  const tokens = [];
  for (let i = 1; i <= VU_ACCOUNTS; i++) {
    const response = http.post(
      `${BASE_URL}/auth/login`,
      JSON.stringify({ email: `lt${i}@loadtest.invalid`, password }),
      { headers: { 'Content-Type': 'application/json' }, tags: { kind: 'setup' } },
    );
    const cookie = response.cookies.access_token;
    if (response.status !== 200 || !cookie) fail(`로그인 실패: lt${i}, status ${response.status}`);
    tokens.push(cookie[0].value);
  }
  return { tokens };
}

export function get(path, name, data, isValid) {
  const headers = {};
  if (data.tokens.length > 0) {
    headers.Authorization = `Bearer ${data.tokens[exec.vu.idInTest % data.tokens.length]}`;
  }

  const response = http.get(`${BASE_URL}${path}`, { headers, tags: { kind: 'target', name } });
  check(response, {
    'status 200': (r) => r.status === 200,
    '결과 있음': (r) => r.status === 200 && isValid(r.json('result')),
  });
}
