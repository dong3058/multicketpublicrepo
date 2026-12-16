// 1단계: 비로그인 조회 최대 TPS 기준선 (task.md 1단계)
//
// 실행 예:
//   k6 run k6/stage1-public-read.js                                   # 전체 경로 섞어서
//   k6 run -e GROUP=db k6/stage1-public-read.js                       # DB 경로만
//   k6 run -e GROUP=redis k6/stage1-public-read.js                    # Redis 경로만
//   k6 run -e GROUP=light k6/stage1-public-read.js                    # 정적·가벼운 조회만
//   k6 run -e START_RATE=50 -e STEP=50 -e STEPS=8 -e STEP_DURATION=1m k6/stage1-public-read.js
//   k6 run -e LOGIN=0 k6/stage1-public-read.js                        # 로그인 없이 (토큰 필요한 GET /notice 제외)
//
// 환경변수
//   BASE_URL       필수 — dev 서버 주소 (저장소에 두지 않는다)
//   GROUP          all | db | redis | light (기본 all)
//   START_RATE     시작 초당 요청 수 (기본 50)
//   STEP           단계마다 늘릴 초당 요청 수 (기본 50)
//   STEPS          단계 수 (기본 6 → 50,100,...,300)
//   STEP_DURATION  단계별 유지 시간 (기본 1m)
//   MAX_VUS        최대 VU (기본 400)
//   ABORT_ERROR    이 오류율을 넘으면 테스트 중단 (기본 0.05) — 공유 dev 서버 보호용
//   LOGIN          1이면 setup에서 테스트 계정으로 한 번 로그인해 토큰 필요 경로(GET /notice)에만 쓴다 (기본 1)
//   MAIL/PASSWORD  로그인 계정 (MAIL 기본 test@test.com, PASSWORD는 필수 — 로그인할 때만)
//   TOKEN          직접 넣으면 로그인 대신 이 access 토큰을 쓴다
import http from 'k6/http';
import { check } from 'k6';
import { Rate, Trend } from 'k6/metrics';

// 대상 서버 주소는 저장소에 두지 않는다 — 실행할 때 -e BASE_URL=... 또는 환경변수로 넣는다.
if (!__ENV.BASE_URL) throw new Error('BASE_URL이 필요합니다 (dev 서버 주소, 예: -e BASE_URL=https://<dev 호스트>)');
const BASE_URL = __ENV.BASE_URL.replace(/\/+$/, '') + '/api/v1';
const GROUP = (__ENV.GROUP || 'all').toLowerCase();
const START_RATE = parseInt(__ENV.START_RATE || '50');
const STEP = parseInt(__ENV.STEP || '50');
const STEPS = parseInt(__ENV.STEPS || '6');
const STEP_DURATION = __ENV.STEP_DURATION || '1m';
const MAX_VUS = parseInt(__ENV.MAX_VUS || '400');
const ABORT_ERROR = parseFloat(__ENV.ABORT_ERROR || '0.05');
const LOGIN = (__ENV.LOGIN || '1') !== '0';
const MAIL = __ENV.MAIL || 'test@test.com';
const PASSWORD = __ENV.PASSWORD || ''; // 저장소에 두지 않는다 — -e PASSWORD=... 로 넣는다

const KEYWORDS = ['뮤지컬', '연극', '난타', '서울', '콘서트', '빨간', '오페라', '대학로'];

// group: db | redis | light,  weight: 같은 그룹 안에서의 호출 비중
const ENDPOINTS = [
  { name: 'performances_list', group: 'db', weight: 3, path: () => '/performances' },
  { name: 'performance_detail', group: 'db', weight: 3, path: (d) => `/performances/${pick(d.ids)}` },
  { name: 'performances_imminent', group: 'db', weight: 2, path: () => '/performances/imminent' },
  { name: 'overseas_list', group: 'db', weight: 2, path: () => '/overseas/performances' },
  { name: 'notice_list', group: 'db', weight: 1, path: () => '/notice/list' },
  // GET /notice는 performanceId(취소 환불 규정) 또는 type=SETTLEMENT_GUIDE(창작자 정산 안내)가 필수다.
  // dev에 해당 공고(CANCEL_REFUND_PAID 등)가 없으면 404지만 공연·공고 조회 쿼리는 그대로 실행되므로 정상 응답으로 센다.
  { name: 'notice_latest', group: 'db', weight: 1, auth: true, okStatus: [200, 404], path: (d) => `/notice?performanceId=${pick(d.ids)}` },
  { name: 'main_banner', group: 'redis', weight: 3, path: () => '/performances/main-banner' },
  { name: 'autocomplete', group: 'redis', weight: 3, path: () => `/performances/autoComplete/${encodeURIComponent(pick(KEYWORDS))}` },
  { name: 'consent_document', group: 'redis', weight: 2, path: () => '/consent-document' },
  { name: 'refund_policy', group: 'light', weight: 2, path: () => '/notice/refund-policy' },
  { name: 'banner', group: 'light', weight: 2, path: () => '/banner' },
  { name: 'app_version', group: 'light', weight: 1, path: () => '/app-version/current?platform=IOS' },
].filter((e) => (GROUP === 'all' || e.group === GROUP) && (!e.auth || __ENV.TOKEN || LOGIN));

const POOL = ENDPOINTS.flatMap((e) => Array(e.weight).fill(e));

const stages = [];
for (let i = 0; i < STEPS; i++) {
  stages.push({ target: START_RATE + STEP * i, duration: '15s' }); // 다음 단계로 상승
  stages.push({ target: START_RATE + STEP * i, duration: STEP_DURATION }); // 유지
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
    // 한계 판정: 오류율 1% / p95 1초. 공유 서버 보호를 위해 ABORT_ERROR 초과 시 즉시 중단.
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

// 로그인은 setup에서 한 번만 한다 — 같은 계정 5회 실패 시 동결·메일 발송이 일어나므로 반복 시도하지 않는다.
// 요청 본문의 이메일 필드명은 email이 아니라 mail이다(LoginFilter). access 토큰은 Authorization 헤더로 온다.
function login() {
  if (__ENV.TOKEN) return __ENV.TOKEN;
  if (!LOGIN) return '';
  if (!PASSWORD) throw new Error('PASSWORD가 필요합니다 (-e PASSWORD=<테스트 계정 비밀번호> 또는 -e TOKEN=<access 토큰>)');
  const res = http.post(`${BASE_URL}/member/request/login`, JSON.stringify({ mail: MAIL, password: PASSWORD }),
    { headers: { 'Content-Type': 'application/json' }, tags: { name: 'setup_login' } });
  const header = res.headers['Authorization'] || res.headers['authorization'] || '';
  if (res.status !== 200 || !header) {
    throw new Error(`로그인 실패 status=${res.status} body=${res.body}`);
  }
  return header.replace(/^Bearer\s+/i, '');
}

export function setup() {
  if (ENDPOINTS.length === 0) throw new Error(`GROUP=${GROUP}에 해당하는 경로가 없습니다`);
  const token = ENDPOINTS.some((e) => e.auth) ? login() : '';
  const res = http.get(`${BASE_URL}/performances`);
  let ids = [];
  try {
    ids = res.json('performanceListDtoList').map((p) => p.id);
  } catch (_) {
    /* 목록 실패 시 아래 기본값 사용 */
  }
  if (ids.length === 0) ids = [848];
  return { ids, token };
}

export default function (data) {
  const ep = pick(POOL);
  const params = { tags: { name: ep.name, group: ep.group }, timeout: '10s' };
  if (ep.auth) params.headers = { Authorization: `Bearer ${data.token}` };
  const res = http.get(BASE_URL + ep.path(data), params);
  const okStatus = ep.okStatus || [200];
  const ok = check(res, { 'status ok': (r) => okStatus.includes(r.status) });
  errors.add(!ok, { name: ep.name });
  trends[ep.name].add(res.timings.duration);
}
