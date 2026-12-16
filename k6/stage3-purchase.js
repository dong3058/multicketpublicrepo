// 3단계: 티켓 구매 흐름 — 무료 공연 예매 → 취소 예상 금액 조회 → 취소를 한 번의 반복으로 묶어 부하를 준다 (task.md 3단계)
//
// 왜 무료 공연인가
//   - 0원 주문은 예매 즉시 SUCCESS로 확정되고(결제 대기·지연 큐 없음), 0원 취소는 PortOne을 호출하지 않는다.
//     그래서 결제대행사를 건드리지 않고 재고 차감·주문 생성·회원 락·재고 복원 트랜잭션만 순수하게 잰다.
//   - 매 반복이 취소로 끝나 재고가 되돌아오고, 회차 누적 매수(PENDING·SUCCESS만 셈)도 쌓이지 않는다.
//
// 실행 예:
//   k6 run -e PERFORMANCE_ID=<공연> -e TICKET_DATE_ID=<회차> k6/stage3-purchase.js
//   k6 run -e START_RATE=1 -e STEPS=1 -e STEP_DURATION=10s ... k6/stage3-purchase.js   # 흐름 확인용
//
// 환경변수
//   BASE_URL            필수 — dev 서버 주소 (저장소에 두지 않는다)
//   BUYER_PASSWORD      필수 — 테스트 관객 계정 공통 비밀번호 (저장소에 두지 않는다)
//   PERFORMANCE_ID / TICKET_DATE_ID  필수 — 테스트 전용 무료 공연·회차
//   BUYER_PREFIX / BUYER_DOMAIN / BUYER_COUNT  계정 k6buyer001@k6.test ~ (기본 k6buyer / k6.test / 100)
//   CANCEL              1이면 예매 뒤 취소까지 (기본 1). 0이면 예매만 — 재고가 줄고 누적 매수가 쌓인다
//   START_RATE / STEP / STEPS / STEP_DURATION  초당 반복(=예매) 수 단계 (기본 10 / 10 / 6 / 1m)
//   MAX_VUS / ABORT_ERROR  (기본 300 / 0.05)
//
// 주의
//   - 테스트 계정은 알림(메일·푸시)을 모두 꺼 둔 상태여야 한다 — 켜져 있으면 예매·취소 안내 메일이 나간다.
//   - 회원 락은 회원마다 걸리므로, 같은 계정이 동시에 두 번 예매하면 뒤 요청이 최대 7초 기다린다.
//     반복마다 계정을 돌아가며 써서(반복 번호 % 계정 수) 겹침을 줄인다.
import http from 'k6/http';
import exec from 'k6/execution';
import { check } from 'k6';
import { Rate, Trend, Counter } from 'k6/metrics';

if (!__ENV.BASE_URL) throw new Error('BASE_URL이 필요합니다 (dev 서버 주소, 예: -e BASE_URL=https://<dev 호스트>)');
const BASE_URL = __ENV.BASE_URL.replace(/\/+$/, '') + '/api/v1';
const BUYER_PASSWORD = __ENV.BUYER_PASSWORD || '';
const PERFORMANCE_ID = parseInt(__ENV.PERFORMANCE_ID || '0');
const TICKET_DATE_ID = parseInt(__ENV.TICKET_DATE_ID || '0');
if (!BUYER_PASSWORD || !PERFORMANCE_ID || !TICKET_DATE_ID) {
  throw new Error('BUYER_PASSWORD, PERFORMANCE_ID, TICKET_DATE_ID가 필요합니다');
}
const BUYER_PREFIX = __ENV.BUYER_PREFIX || 'k6buyer';
const BUYER_DOMAIN = __ENV.BUYER_DOMAIN || 'k6.test';
const BUYER_COUNT = parseInt(__ENV.BUYER_COUNT || '100');
const CANCEL = (__ENV.CANCEL || '1') !== '0';
const START_RATE = parseInt(__ENV.START_RATE || '10');
const STEP = parseInt(__ENV.STEP || '10');
const STEPS = parseInt(__ENV.STEPS || '6');
const STEP_DURATION = __ENV.STEP_DURATION || '1m';
const MAX_VUS = parseInt(__ENV.MAX_VUS || '300');
const ABORT_ERROR = parseFloat(__ENV.ABORT_ERROR || '0.05');

const stages = [];
for (let i = 0; i < STEPS; i++) {
  stages.push({ target: START_RATE + STEP * i, duration: '15s' });
  stages.push({ target: START_RATE + STEP * i, duration: STEP_DURATION });
}

const errors = new Rate('errors');
const flowOk = new Rate('flow_ok');
const durPurchase = new Trend('dur_purchase', true);
const durCancelAmount = new Trend('dur_cancel_amount', true);
const durCancel = new Trend('dur_cancel', true);
const failures = new Counter('failures');

export const options = {
  setupTimeout: '5m',
  scenarios: {
    ramp: {
      executor: 'ramping-arrival-rate',
      startRate: START_RATE,
      timeUnit: '1s',
      preAllocatedVUs: Math.min(50, MAX_VUS),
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

// 계정마다 한 번만 로그인한다(5회 실패 시 동결되므로 재시도하지 않는다). 본문 필드는 email이 아니라 mail이다.
export function setup() {
  const tokens = [];
  for (let i = 1; i <= BUYER_COUNT; i++) {
    const mail = `${BUYER_PREFIX}${String(i).padStart(3, '0')}@${BUYER_DOMAIN}`;
    const res = http.post(`${BASE_URL}/member/request/login`, JSON.stringify({ mail, password: BUYER_PASSWORD }),
      { headers: { 'Content-Type': 'application/json' }, tags: { name: 'setup_login' } });
    const header = res.headers['Authorization'] || res.headers['authorization'] || '';
    if (res.status !== 200 || !header) throw new Error(`${mail} 로그인 실패 status=${res.status} body=${res.body}`);
    tokens.push(header.replace(/^Bearer\s+/i, ''));
  }
  console.log(`setup: 로그인 ${tokens.length}개`);
  return { tokens };
}

function fail(step, res) {
  failures.add(1, { step, status: String(res.status) });
  if (Math.random() < 0.05) console.warn(`${step} 실패 status=${res.status} body=${String(res.body).slice(0, 200)}`);
}

export default function (data) {
  const idx = exec.scenario.iterationInTest % data.tokens.length;
  const headers = { Authorization: `Bearer ${data.tokens[idx]}`, 'Content-Type': 'application/json' };
  const n = String(idx + 1).padStart(3, '0');

  // 1. 예매 — 무료라 응답 status가 바로 SUCCESS여야 한다.
  const purchase = http.post(`${BASE_URL}/ticket/purchase`, JSON.stringify({
    ticketDateId: TICKET_DATE_ID,
    performanceId: PERFORMANCE_ID,
    ticketItems: [{ ticketType: 'NORMAL', count: 1 }],
    buyerName: `k6구매자${n}`,
    buyerBirthDate: '1995-01-01',
    buyerEmail: `${BUYER_PREFIX}${n}@${BUYER_DOMAIN}`,
    buyerPhoneNumber: `0109000${String(idx + 1).padStart(4, '0')}`,
  }), { headers, tags: { name: 'purchase' }, timeout: '15s' });
  durPurchase.add(purchase.timings.duration);
  let body = null;
  try { body = purchase.json(); } catch (e) { /* 본문이 JSON이 아님 */ }
  const purchased = check(purchase, {
    'purchase 200': (r) => r.status === 200,
    'purchase SUCCESS': () => body && body.status === 'SUCCESS' && body.paymentId,
  });
  errors.add(!purchased, { name: 'purchase' });
  if (!purchased) { fail('purchase', purchase); flowOk.add(false); return; }
  if (!CANCEL) { flowOk.add(true); return; }

  // 2. 취소 예상 금액 조회 — 결과가 Redis에 캐싱돼야 취소가 된다. 0원이라 PortOne을 부르지 않는다.
  const amount = http.get(`${BASE_URL}/order/ticket/${body.paymentId}/cancel-amount`,
    { headers, tags: { name: 'cancel_amount' }, timeout: '15s' });
  durCancelAmount.add(amount.timings.duration);
  const amountOk = check(amount, { 'cancel-amount 200': (r) => r.status === 200 });
  errors.add(!amountOk, { name: 'cancel_amount' });
  if (!amountOk) { fail('cancel_amount', amount); flowOk.add(false); return; }

  // 3. 취소 — 0원 취소는 PortOne 없이 재고 복원 + CANCEL 확정만 한다.
  const cancel = http.post(`${BASE_URL}/order/ticket/cancel`,
    JSON.stringify({ paymentId: body.paymentId, reason: 'k6 구매 흐름 부하 테스트' }),
    { headers, tags: { name: 'cancel' }, timeout: '15s' });
  durCancel.add(cancel.timings.duration);
  const cancelOk = check(cancel, { 'cancel 200': (r) => r.status === 200 });
  errors.add(!cancelOk, { name: 'cancel' });
  if (!cancelOk) fail('cancel', cancel);
  flowOk.add(cancelOk);
}
