// 2단계: 로그인 후 조회 — 토큰 검증(JwtAuthFilter)·회원 정보 조회가 더해진 경로의 최대 TPS (task.md 2단계)
//
// 실행 예:
//   k6 run k6/stage2-member-read.js                                    # 전체 경로 섞어서 50→400 TPS
//   k6 run -e START_RATE=10 -e STEP=10 -e STEPS=6 k6/stage2-member-read.js
//   k6 run --summary-export out.json --out csv=out.csv k6/stage2-member-read.js
//
// 환경변수
//   BASE_URL       필수 — dev 서버 주소 (저장소에 두지 않는다)
//   START_RATE / STEP / STEPS / STEP_DURATION / MAX_VUS / ABORT_ERROR — stage1과 같다
//   MAIL/PASSWORD  로그인 계정 (MAIL 기본 test@test.com, PASSWORD는 필수 — CREATOR 계정이라 /creator/** 도 호출 가능)
//   TOKEN          직접 넣으면 로그인 대신 이 access 토큰을 쓴다
//
// 주의
//   - 계정 하나로 모든 요청을 보낸다 — 회원 단위 캐시(Redis 회원 정보 등)가 늘 맞는 유리한 조건이라
//     실제 다수 사용자보다 낙관적인 수치다.
//   - 결제(PortOne) 관련 경로(confirm/cancel/cancel-amount/cash-receipt)는 호출하지 않는다.
//     /order/ticket/{paymentId}는 DB 주문 조회만 하는 GET이다.
import http from 'k6/http';
import { check } from 'k6';
import { Rate, Trend } from 'k6/metrics';

// 대상 서버 주소는 저장소에 두지 않는다 — 실행할 때 -e BASE_URL=... 또는 환경변수로 넣는다.
if (!__ENV.BASE_URL) throw new Error('BASE_URL이 필요합니다 (dev 서버 주소, 예: -e BASE_URL=https://<dev 호스트>)');
const BASE_URL = __ENV.BASE_URL.replace(/\/+$/, '') + '/api/v1';
const START_RATE = parseInt(__ENV.START_RATE || '50');
const STEP = parseInt(__ENV.STEP || '50');
const STEPS = parseInt(__ENV.STEPS || '8');
const STEP_DURATION = __ENV.STEP_DURATION || '1m';
const MAX_VUS = parseInt(__ENV.MAX_VUS || '800');
const ABORT_ERROR = parseFloat(__ENV.ABORT_ERROR || '0.05');
const MAIL = __ENV.MAIL || 'test@test.com';
const PASSWORD = __ENV.PASSWORD || ''; // 저장소에 두지 않는다 — -e PASSWORD=... 로 넣는다

const ENDPOINTS = [
  { name: 'member_me', weight: 3, path: () => '/member/me' },
  { name: 'order_list', weight: 2, path: () => `/order/orders/0?filter=${pick(['SUCCESS', 'CANCEL'])}` },
  { name: 'order_detail', weight: 2, needs: 'paymentIds', path: (d) => `/order/ticket/${pick(d.paymentIds)}` },
  { name: 'favorites', weight: 2, path: () => '/favorites?performanceType=PERFORMANCE' },
  { name: 'blocks', weight: 1, path: () => '/blocks' },
  { name: 'recommend', weight: 2, path: () => '/performances/recommend' },
  { name: 'creator_list', weight: 2, path: () => '/creator/list/0?filter=ONGOING' },
  { name: 'creator_detail', weight: 2, needs: 'creatorIds', path: (d) => `/creator/detail/${pick(d.creatorIds)}` },
];

const stages = [];
for (let i = 0; i < STEPS; i++) {
  stages.push({ target: START_RATE + STEP * i, duration: '15s' });
  stages.push({ target: START_RATE + STEP * i, duration: STEP_DURATION });
}

const errors = new Rate('errors');
const trends = {};
for (const e of ENDPOINTS) trends[e.name] = new Trend(`dur_${e.name}`, true);

export const options = {
  scenarios: {
    ramp: {
      executor: 'ramping-arrival-rate',
      startRate: START_RATE,
      timeUnit: '1s',
      preAllocatedVUs: Math.min(100, MAX_VUS),
      maxVUs: MAX_VUS,
      stages,
    },
  },
  thresholds: {
    errors: [
      { threshold: 'rate<0.01' },
      { threshold: `rate<${ABORT_ERROR}`, abortOnFail: true, delayAbortEval: '20s' },
    ],
    http_req_duration: ['p(95)<1000'],
  },
  summaryTrendStats: ['avg', 'med', 'p(90)', 'p(95)', 'p(99)', 'max'],
};

function pick(arr) {
  return arr[Math.floor(Math.random() * arr.length)];
}

function firstList(body) {
  if (Array.isArray(body)) return body;
  for (const v of Object.values(body || {})) if (Array.isArray(v)) return v;
  return [];
}

// 로그인은 setup에서 한 번만 한다 — 같은 계정 5회 실패 시 동결·메일 발송이 일어나므로 반복 시도하지 않는다.
// 요청 본문의 이메일 필드명은 email이 아니라 mail이다(LoginFilter). access 토큰은 Authorization 헤더로 온다.
function login() {
  if (__ENV.TOKEN) return __ENV.TOKEN;
  if (!PASSWORD) throw new Error('PASSWORD가 필요합니다 (-e PASSWORD=<테스트 계정 비밀번호> 또는 -e TOKEN=<access 토큰>)');
  const res = http.post(`${BASE_URL}/member/request/login`, JSON.stringify({ mail: MAIL, password: PASSWORD }),
    { headers: { 'Content-Type': 'application/json' }, tags: { name: 'setup_login' } });
  const header = res.headers['Authorization'] || res.headers['authorization'] || '';
  if (res.status !== 200 || !header) throw new Error(`로그인 실패 status=${res.status} body=${res.body}`);
  return header.replace(/^Bearer\s+/i, '');
}

export function setup() {
  const token = login();
  const headers = { Authorization: `Bearer ${token}` };
  const get = (path) => http.get(BASE_URL + path, { headers, tags: { name: 'setup' } });

  // 주문 상세에 쓸 paymentId — 결제 완료·취소 주문 첫 페이지에서 모은다.
  const paymentIds = ['SUCCESS', 'CANCEL']
    .flatMap((f) => firstList(get(`/order/orders/0?filter=${f}`).json()))
    .map((o) => o.paymentId)
    .filter((id) => id);
  // 창작자 공연 상세에 쓸 공연 id — 본인 공연 목록 첫 페이지에서 모은다.
  const creatorIds = firstList(get('/creator/list/0?filter=ONGOING').json())
    .map((p) => p.performanceId)
    .filter((id) => id);

  console.log(`setup: paymentIds=${paymentIds.length}, creatorIds=${creatorIds.length}`);
  return { token, paymentIds, creatorIds };
}

let pool = null;

export default function (data) {
  // 데이터가 없는 경로(예: 주문이 하나도 없는 계정의 주문 상세)는 빼고 가중치대로 고른다.
  if (pool === null) {
    pool = ENDPOINTS.filter((e) => !e.needs || data[e.needs].length > 0).flatMap((e) => Array(e.weight).fill(e));
  }
  const ep = pick(pool);
  const res = http.get(BASE_URL + ep.path(data), {
    headers: { Authorization: `Bearer ${data.token}` },
    tags: { name: ep.name },
    timeout: '10s',
  });
  const ok = check(res, { 'status 200': (r) => r.status === 200 });
  errors.add(!ok, { name: ep.name });
  trends[ep.name].add(res.timings.duration);
}
