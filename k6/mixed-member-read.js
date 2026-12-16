// 1단계(공개 조회) + 2단계(로그인 후 조회) 경로를 섞은 혼합 부하 — 모든 요청을 로그인 계정 토큰으로 보낸다.
// 실제 트래픽은 공개 조회(목록·상세·배너 등)가 대부분이라 기본 비율을 공개 80% / 회원 전용 20%로 둔다.
//
// 실행 예:
//   k6 run k6/mixed-member-read.js                                    # 50→400 TPS, 공개 80% / 회원 20%
//   k6 run -e PUBLIC_RATIO=0.9 k6/mixed-member-read.js                # 공개 90% / 회원 10%
//   k6 run --summary-export out.json --out csv=out.csv k6/mixed-member-read.js
//
// 환경변수
//   BASE_URL / START_RATE / STEP / STEPS / STEP_DURATION / MAX_VUS / ABORT_ERROR — stage1·stage2와 같다
//   PUBLIC_RATIO   공개 조회 경로 비율 (기본 0.8, 나머지는 회원 전용 경로)
//   MAIL/PASSWORD  로그인 계정 (MAIL 기본 test@test.com, PASSWORD는 필수 — CREATOR 계정)
//   TOKEN          직접 넣으면 로그인 대신 이 access 토큰을 쓴다
//
// 주의
//   - 로그인 상태로 공개 목록·상세를 부르면 즐겨찾기·차단 반영과 조회 로그(@LogUserAction → 회원 조회 + outbox
//     적재)가 더해져, 같은 경로라도 1단계(비로그인)보다 요청당 DB 작업이 많다.
//   - 계정 하나로 보내므로 회원 정보 캐시가 늘 맞는 낙관적 조건이다.
//   - 결제(PortOne)·이니시스·메일 경로는 호출하지 않는다.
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
const PUBLIC_RATIO = parseFloat(__ENV.PUBLIC_RATIO || '0.8');
const MAIL = __ENV.MAIL || 'test@test.com';
const PASSWORD = __ENV.PASSWORD || ''; // 저장소에 두지 않는다 — -e PASSWORD=... 로 넣는다

const KEYWORDS = ['뮤지컬', '연극', '난타', '서울', '콘서트', '빨간', '오페라', '대학로'];

// 1단계 공개 조회 경로 — 가중치는 stage1-public-read.js와 같다.
const PUBLIC = [
  { name: 'performances_list', weight: 3, path: () => '/performances' },
  { name: 'performance_detail', weight: 3, path: (d) => `/performances/${pick(d.performanceIds)}` },
  { name: 'performances_imminent', weight: 2, path: () => '/performances/imminent' },
  { name: 'overseas_list', weight: 2, path: () => '/overseas/performances' },
  { name: 'notice_list', weight: 1, path: () => '/notice/list' },
  // dev에 해당 공고가 없으면 404지만 공연·공고 조회 쿼리는 실행되므로 정상으로 센다.
  { name: 'notice_latest', weight: 1, okStatus: [200, 404], path: (d) => `/notice?performanceId=${pick(d.performanceIds)}` },
  { name: 'main_banner', weight: 3, path: () => '/performances/main-banner' },
  { name: 'autocomplete', weight: 3, path: () => `/performances/autoComplete/${encodeURIComponent(pick(KEYWORDS))}` },
  { name: 'consent_document', weight: 2, path: () => '/consent-document' },
  { name: 'refund_policy', weight: 2, path: () => '/notice/refund-policy' },
  { name: 'banner', weight: 2, path: () => '/banner' },
  { name: 'app_version', weight: 1, path: () => '/app-version/current?platform=IOS' },
];

// 2단계 회원 전용 경로 — 가중치는 stage2-member-read.js와 같다.
const MEMBER = [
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
for (const e of [...PUBLIC, ...MEMBER]) trends[e.name] = new Trend(`dur_${e.name}`, true);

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

  let performanceIds = firstList(get('/performances').json()).map((p) => p.id).filter((id) => id);
  if (performanceIds.length === 0) performanceIds = [848];
  const paymentIds = ['SUCCESS', 'CANCEL']
    .flatMap((f) => firstList(get(`/order/orders/0?filter=${f}`).json()))
    .map((o) => o.paymentId)
    .filter((id) => id);
  const creatorIds = firstList(get('/creator/list/0?filter=ONGOING').json())
    .map((p) => p.performanceId)
    .filter((id) => id);

  console.log(`setup: performanceIds=${performanceIds.length}, paymentIds=${paymentIds.length}, creatorIds=${creatorIds.length}`);
  return { token, performanceIds, paymentIds, creatorIds };
}

let publicPool = null;
let memberPool = null;

export default function (data) {
  if (publicPool === null) {
    const usable = (e) => !e.needs || data[e.needs].length > 0;
    publicPool = PUBLIC.filter(usable).flatMap((e) => Array(e.weight).fill(e));
    memberPool = MEMBER.filter(usable).flatMap((e) => Array(e.weight).fill(e));
  }
  const ep = pick(Math.random() < PUBLIC_RATIO ? publicPool : memberPool);
  const res = http.get(BASE_URL + ep.path(data), {
    headers: { Authorization: `Bearer ${data.token}` },
    tags: { name: ep.name },
    timeout: '10s',
  });
  const okStatus = ep.okStatus || [200];
  const ok = check(res, { 'status ok': (r) => okStatus.includes(r.status) });
  errors.add(!ok, { name: ep.name });
  trends[ep.name].add(res.timings.duration);
}
