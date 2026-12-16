# k6 부하 테스트 환경

조회 성능 개선(요청당 SQL 줄이기)과 재고 쓰기 개선(SQL 한 문장 CTE)을 잴 때 쓴 스크립트와 측정 조건이다.
대상 서버 주소·계정 비밀번호는 저장소에 두지 않는다 — 실행할 때 `-e BASE_URL=...` 등 환경변수로 넣는다.

## 공통 조건

| 항목 | 값 |
| --- | --- |
| 대상 | dev 서버 1대 (운영 서버에서는 돌리지 않는다). DB는 Supabase PostgreSQL, 풀러 session 모드 |
| 도구 | k6 `ramping-arrival-rate` — 초당 요청(반복) 수를 단계적으로 올린다 |
| 한계 판정 | p95 지연이 급증하거나 오류율이 1%를 넘는 지점 |
| 자동 중단 | 오류율이 `ABORT_ERROR`(기본 5%)를 넘으면 중단 — dev 서버를 다른 작업과 공유하므로 보호용 |
| 지표 | k6 결과 + Grafana(Prometheus): `hikaricp_connections_active/pending`, `tomcat_threads_busy_threads` |
| SQL 횟수 | Hibernate 통계(`generate_statistics`)로 경로별 요청당 SQL을 세고, `*QueryCountTest`로 고정 |

## 조회 성능 — `stage1-public-read.js` (비로그인 조회)

```bash
k6 run -e BASE_URL=<dev 주소> k6/stage1-public-read.js                  # 전체 경로 섞어서
k6 run -e BASE_URL=<dev 주소> -e GROUP=db k6/stage1-public-read.js      # DB 경로만
```

| 항목 | 값 |
| --- | --- |
| 경로 | 비로그인 공개 GET 11개 (공연 목록·상세·임박, 해외 공연, 공지, 배너, 앱 버전, 약관 등) |
| 경로 묶음 | `GROUP=db` / `redis` / `light` 로 나눠 어느 자원이 먼저 막히는지 구분 |
| 부하 | 초당 50건부터 1분마다 +50건 (`START_RATE` / `STEP` / `STEPS` / `STEP_DURATION`) |
| 커넥션 실험 | Hikari 최대 커넥션 10 → 20 → 30, 대기 시간 30초 → 3초(고갈이 오류로 바로 드러나게). 풀 크기는 서버 `.env`의 `HIKARI_MAX_POOL`로 바꾼다 (기본 10, 측정 당시 30) |
| 고정 테스트 | `PerformanceListQueryCountTest`(목록·임박·추천 SQL 2번), `MemberReadQueryCountTest`(공연 상세 로그인·비로그인 SQL 1번) |

## 재고 쓰기 — `stage3-purchase.js` (예매·취소)

```bash
k6 run -e BASE_URL=<dev 주소> -e BUYER_PASSWORD=<테스트 관객 비밀번호> \
       -e PERFORMANCE_ID=<테스트 공연> -e TICKET_DATE_ID=<테스트 회차> k6/stage3-purchase.js
```

| 항목 | 값 |
| --- | --- |
| 1흐름 | 한 회원의 무료 공연 예매 → 취소 예상 금액 조회 → 취소 (요청 3개) |
| 무료 공연인 이유 | 0원 주문은 즉시 확정되고 0원 취소는 PortOne을 부르지 않아, 결제대행사 없이 재고 트랜잭션만 잰다 |
| 데이터 | 테스트 전용 공연·회차 1개(재고 100만 장), 테스트 관객 100명(`k6buyer001@k6.test`~)이 번갈아 예매. 알림은 모두 꺼 둔다 |
| 부하 | 초당 10흐름부터 1분마다 +10, 초당 60흐름까지. 요청 제한 시간 15초 |
| 사후 확인 | 남은 주문 모두 취소 후 DB에서 재고·주문·구매 기록·회원 스냅샷이 맞는지 직접 확인 |
| 고정 테스트 | `StockWriteBehaviorIntegrationTest`(저장된 행 컬럼 단위, 동시 예매·취소 경합), `PurchaseCancelQueryCountTest`(요청별 SQL·커넥션 횟수) |

## 한계

- 로그인 경로는 테스트 계정 하나로 쟀다 — 회원 캐시 미스·회원당 요청 제한은 반영되지 않는다.
- 재고 쓰기는 회차 1개에 몰린 부하다. 여러 공연이 동시에 팔리는 상황의 한계와는 다르다.
- dev 서버를 다른 작업과 공유하므로 측정 중 다른 작업의 영향이 섞일 수 있다.
