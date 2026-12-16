# TODO

- **옛 단일 outbox 큐(`outboxEventQueue`) 제거**
  - **어디서**: `MqConstants.LEGACY_OUTBOX_EVENT_QUEUE`, `RabbitMqManager.outboxEventSetting`의 옛 큐 선언·소비.
  - **무엇을**: 타입별 큐(`outbox.<타입명>`)로 나눈 뒤 새로 발행하는 곳은 없고, 배포 전에 쌓인 메시지를 비우려고만 소비한다.
  - **남은 일**: 운영·dev RabbitMQ에서 `outboxEventQueue`가 비어 있는지 확인한 뒤 선언·소비 코드와 상수를 지우고, 브로커에서 큐를 삭제한다.

- **KOPIS 월별 집계 0건 전송 개발 서버 확인 중**
  - **어디서**: `infra/.../kopisrest/service/KopisSendService.sendMonthlySumListChunk`.
  - **무엇을**: 센터 안내("월별 집계의 경우 0건으로 보내주시면 됩니다")에 따라 월별 0건을 더미 1건(전부 0) + 헤더
    1/1/1로 보낸다. 헤더 0 + 더미 1건은 1015(헤더와 데이터 건수 불일치), 헤더 0 + 빈 목록은 1002(items 필수)로
    거절됐다.
  - **남은 일**: 개발 서버에서 0000을 받는지 확인한다. 거절되면 응답 코드를 들고 센터에 형식을 다시 묻는다.

- (임시) **해외 공연 묶음 백필 비활성화**
  - **어디서**: `app/.../performance/overseas/batch/OverseaGroupBackfillScheduler.java`의 `@Component`(주석 처리).
  - **무엇을**: 기동 완료 시 묶음 이관 대상이 남아 있으면 `overseaGroupBackfillJob`을 돌리던 트리거를 껐다.
    Job 빈(`OverseaGroupBackfillBatchConfig`)은 그대로라 다시 켜면 남은 대상부터 이어서 돈다.
  - **되살릴 때**: `@Component` 주석을 해제한다(`OverseaOriginBackfillScheduler`와 같은 방식).

- **KOPIS 전송 스케줄 운영 전환 후 남은 정리**
  - **어디서**: `KopisSendScheduler`의 `@Scheduled` 두 개는 복원했고 연동 테스트용 수동 실행 경로
    (`KopisrestTestController`)는 삭제했다.
  - **남은 것**: dev 서버 `.env`에 `KOPISREST_SCHEDULE_ENABLED=false`를 넣어 dev 전송을 끈다(미설정이면 켜짐). 운영 서버 `.env`에 `KOPISREST_BASE_URL`(운영 포트 9000)·운영용 `KOPISREST_ACCESS_KEY`를 넣는다
    (비어 있으면 기본값인 개발 서버 9999로 나간다). 테스트 데이터(changelog 106, `kopis-test` context)가 들어간 DB는
    rollback SQL로 지우고 `LIQUIBASE_CONTEXTS`를 `default`로 되돌린다 — 남아 있으면 매일 00시 배치가 그대로 전송한다.

- 애플 로그인 추가
- 정산 시스템 구현
- **공연 시즌 구조 후속 정리** (fix/performance) — (1) (해결됨) 옛 오픈런 테이블은
  `120-drop-legacy-open-run-tables.sql`로 삭제했다. (2) (해결됨) 공연 비정규화 값은 활성 시즌 기준이며, 시즌 경계를 넘으면 매일 00:30 `PerformanceSeasonSyncScheduler`와
  공개 상세 조회가 갱신한다(최대 하루 지연 — 그 사이 활성 시즌이 끝난 오픈런은 목록에서 빠질 수 있음). (3) (해결됨) 정산은 일반 공연·오픈런·시즌 구분 없이 지난 회차 단위(`ticket_date.settled_at`)로 통합했다(예전에는 오픈런만
  매월 10일 배치였다). (4) 기존 오픈런 공연은 1번 시즌의
  마지막 회차(예전 배치가 만든 2개월치)에서 끝나므로, 계속 판매하려면 창작자가 다음 시즌을 등록해야 한다.
- (해결됨, fix/performance) **탈퇴 창작자 공연의 정산 생성 누락** — 정산 생성 배치가 회차 기준으로 바뀌면서 공연 삭제
  여부를 보지 않게 했다. 탈퇴·삭제로 삭제 표시된 공연도 회차가 지나면 정산이 생성된다. `docs/PLAN_WITHDRAWN_CREATOR_SETTLEMENT.md` 참고.
- **회원 단위 예매 락(`MemberPurchaseLock`)은 단일 인스턴스 전제** — JVM 메모리(Caffeine) 락이라 앱
  인스턴스를 2대 이상으로 늘리면 같은 회원의 동시 예매가 서로 다른 인스턴스에서 회차 누적 매수 한도를
  넘길 수 있다(DB 유니크 인덱스 `uq_orders_member_ticket_date_active`는 changelog 098에서 제거돼 DB 차원의
  방어선이 없다). 스케일아웃 전에 Redisson `@DistributedLock`(회원 id 키, 트랜잭션 바깥)으로 교체할 것.
- (해결됨) **KOPIS 데이터 송신(kopisrest) — 남은 필드 공백(Performance 기능 추가 필요)**
  - **어디서**: `kopisrest/mapper/KopisTicketItemMapper.java`, `performance/Performance.java`,
    공연 등록/수정 요청 DTO, `db/changelog/changes/105-add-kopis-send-info-to-performance.sql`.
  - **무엇을**: rules.pdf로 대부분의 필드 매핑을 확정했고, 같은 날 결제+취소 주문도
    `resolveEventTypes` OR 판정으로 둘 다 보고한다. 마지막까지 placeholder였던 4개 필드는 이렇게 정리했다.
    - `visitPrf`(내한공연 여부): 이 앱 공연에 해당이 없어 저장하지 않고 항상 `N`.
    - `prfOriginator`/`singleSale`/`awards`: 공연 등록/수정 시 `kopisSendEnabled=true`일 때만 선택 입력.
      비어 있으면 "극작가 없음"/`N`/"수상실적 없음"으로 보낸다.
    - `kopisSendEnabled`(전송 여부)가 배치 대상 필터가 됐다 — 전송 on인 공연의 인앱 주문만(KOPIS에서
      받아온 공연 제외, 0원 포함).
    - 전송 여부는 판매 이력(결제 확정 주문, 이후 취소 포함)이 생기면 일반/오픈런 모두 바꿀 수 없다 —
      판매 도중 바뀌면 KOPIS에 예매 없는 취소가 가거나 이미 보낸 예매의 취소가 빠지기 때문이다.
      극작가/단독판매/수상실적은 기존 수정 규칙(일반 공연은 시작 이후 잠금)을 따른다.
  - 같은 맥락에서 처리 완료: `ntssMthdCode`는 주문 생성 시 `DeviceTypeResolver`(User-Agent)로 판별한
    예매 경로(WEB/MOBILE, `Order.reservationChannel`)로 전송한다. `prfAge`는 "15세 이상"/"전체" 텍스트로,
    `genreNmDetail`은 이 앱 대표 장르명(`GenreType.koreanName`)으로 바꿨다.
- (해결됨) **KOPIS 데이터 송신(kopisrest) — ticketList 추출 재시도 시 KopisOutboundItem 중복 INSERT**
  - **어디서**: `kopisrest/batch/KopisDailyBatchConfig.java`(`ticketExtractQueryProvider`),
    `kopisrest/entity/KopisOutboundItem.java`(`ticketInnb`/`eventType`),
    `db/changelog/changes/103-kopis-outbound-item-ticket-innb.sql`.
  - **무엇을/왜**: `ticketExtractWorkerStep`이 청크(100건)마다 별도 트랜잭션 커밋이라, 파티션
    중간에 죽고 재시작하면(Reader가 `saveState(false)`) 이미 커밋된 주문이 다시 뽑혀 중복
    INSERT될 수 있었다.
  - **어떻게 고쳤나**: 주된 방어선은 **Reader 쿼리의 `NOT EXISTS` 필터**다 — 이미 이 gubun/
    targetDate로 한 행이라도 스테이징된 주문은 애초에 다시 안 뽑는다(예외/skip에 의존 안 함,
    `skipLimit`에 안 걸림). `(gubun, target_date, ticket_innb, event_type)` 유니크 제약은 그
    필터를 우회하는 예기치 못한 경로에 대한 2차 방어선이다(`event_type`까지 키에 넣은 이유는
    같은 날 예매+취소가 둘 다 일어나면 같은 티켓이 같은 날 같은 `ticket_innb`로 두 행이 정상
    적으로 들어가기 때문 — `event_type` 없인 그 정상 케이스까지 충돌한다). `KopisOutboundItem`에
    `ticket_innb`/`event_type` 컬럼을 추가해 DB 제약으로 걸 수 있게 했다(기존엔 `payload` JSON
    안에만 있었다). 단순 try-catch로 청크 트랜잭션을 안 깨뜨리는 방식은 안 됨 — Postgres는 트랜잭션
    안에서 SQL 에러가 한 번 나면 그 트랜잭션 전체가 aborted 상태가 돼서, Java에서 예외를 잡아도
    같은 트랜잭션의 이후 쿼리가 전부 실패한다(SAVEPOINT 없이는). Spring Batch의 기존
    `.faultTolerant().skipLimit(10).skip(Exception.class)`는 그대로 2차 안전망으로 남겨뒀다.
    `KopisSummaryExtractionService.stageAggregates()`는 애초에 이 문제가 없었다(청크 없이
    `@Transactional` 메서드 하나가 파티션 범위 전체를 한 트랜잭션으로 처리해 재시도가 깨끗하다).
- (해결됨, 리뷰 반영 6-3·6-4) **창작자 전체 예매자 통합 목록에 posterUrl/genres 추가, 전체 정산
  목록에 posterUrl 추가 + 예매일/회차일 라벨 혼동 해소**
  - **어디서**: `creator/CreatorReservationHistoryRowDto.java`, `payment/repository/
    OrderAdvanceRepositoryImpl.java`(`getReservationHistoryRowsForCreator`, 신규
    `assignGenresToReservationHistoryRows`), `settlement/dto/CreatorSettlementListDto.java`,
    `creator/CreatorController.java`(두 엔드포인트 Swagger 설명), 테스트
    `CreatorReservationHistoryRowDtoTest.java`.
  - **무엇을**: (6-3, `GET /creator/reservations/list/{cursorId}`) 응답 행에 `posterUrl`(공연
    포스터 이미지 URL)과 `genres`(공연 장르 목록, 최대 3개)를 추가했다. (6-4,
    `GET /creator/settlement/list/{cursorId}`) 응답 행에 `posterUrl`을 추가하고, `createDate`
    필드명을 `settlementCreatedAt`으로 바꾸며 설명을 보강했다(+ `roundDateTime` 설명도 "예매일이
    아니다"를 명시).
  - **왜**: 외부 리뷰(6-3/6-4 항목)에서 두 목록 다 목록 화면에 흔히 필요한 `posterUrl`이 빠졌고,
    6-3은 `genres`도 빠졌다고 지적했다 — 실제로 이 코드베이스의 다른 모든 공연 목록류 응답
    (`PerformanceListDto`, `OrderListDto`가 참조하는 `perf.posterUrl` 등)은 포스터를 당연히
    포함하고 있어서 이 두 화면만 빠진 게 일관성 문제였다. 6-4의 "예매일/회차일 라벨 혼동"은,
    `roundDateTime`(관람일=회차)과 이름이 모호했던 `createDate`(정산 row가 생성된 시각, 예매일도
    관람일도 아님)가 나란히 있어 후자를 "예매일"로 오인하기 쉬웠던 것을 가리킨다 — 필드명 자체를
    `settlementCreatedAt`으로 바꿔 명시적으로 구분했다.
  - **어떻게**: `posterUrl`은 두 화면 다 단순 스칼라라 기존 프로젝션/엔티티 매핑에 필드 하나만
    추가하면 됐다(6-4는 `settlement.getPerformance().getPosterUrl()`을 그대로 담는 엔티티 기반
    매핑이라 쿼리 변경도 필요 없었다). 6-3의 `genres`는 그렇게 간단하지 않았다 — 공연 하나에
    장르가 최대 3개까지 붙을 수 있는데, 이 화면의 메인 쿼리는 이미
    `log.count.sum()`으로 매수를 집계(GROUP BY)하고 있어서 장르 연관관계까지 그대로 join하면
    장르 개수만큼 매수가 fan-out되어 집계가 깨진다. 그래서 이 리포지토리에 이미 있던
    `getOrderList`의 TicketInfo 2차 쿼리 조립과 같은 패턴을 그대로 따라, 페이지(최대 10건)의
    `performanceId`만 모아 `GenreAssociation`을 별도로 한 번 더 조회해 `Map<Long, List<GenreType>>`
    로 묶고, `CreatorReservationHistoryRowDto.assignGenres()`(새 mutable 세터, 나머지 필드는
    전부 `final`이라 이 필드만 예외)로 각 행에 채워 넣는다(`assignGenresToReservationHistoryRows`
    신규 private 메서드). 이 배치 조회는 페이지당 한 번만 실행되므로 N+1이 아니다.
- (해결됨, 사용자 추가 지시) **Area는 Performance/KOPIS 매핑 전용으로 좁히고 그 외(회원 선호 지역·
  주문/로그 스냅샷·창작자 벤치마크·추천)는 전부 Region으로 통일 + 이 브랜치가 추가한 changelog
  파일을 1개로 병합**
  - **어디서**: `member/domain/entity/Member.java`(`area`→`region` 필드, `updateGenreAndArea`→
    `updateGenreAndRegion`), `member/dto/MemberResponse.java`/`MemberUpdateRequest.java`,
    `admin/dto/AdminMemberResponse.java`, `payment/entity/OrderMemberSnapshot.java`,
    `UserLog/UserLog.java`/`UserLog/repository/UserLogJdbcRepository.java`(raw JDBC INSERT문의
    컬럼명도 함께), `UserLog/metadata/performance/PerformanceViewMetaData.java`
    (`performanceArea`→`performanceRegion`), `payment/repository/OrderAdvanceRepositoryImpl.java`
    (`getPeerPerformanceIds`), `creator/CreatorService.java`(`buildBenchmark`)/
    `creator/dto/BenchmarkDto.java`, `performance/repository/AdvancePerformanceRepository.java`
    (`getRecommendPerformance`). 반대로 `Performance.area`/`PerformanceRegisterRequest`/
    `PerformanceUpdateRequest`/`PerformanceDetail`/`AdminPerformanceDetailResponse`/
    `CreatorPerformanceDetailResponse`/`PerformanceJdbcRepository`는 전부 `Area` 그대로 뒀다.
    마이그레이션은 `079-fix-api-branch-schema-changes.sql` 하나로(옛 `079-remap-region-to-
    province-level.sql`/`080-order-payment-method.sql` 삭제).
  - **무엇을**: `Member`/`OrderMemberSnapshot`/`UserLog`의 `area: Area` 필드를 `region: Region`
    으로 바꾸고, DB 컬럼도 `area`→`region`으로 이름을 맞춰 바꿨다(값도 `Region` 체계로 재계산).
    `OrderAdvanceRepositoryImpl.getPeerPerformanceIds`(창작자 대시보드 벤치마크의 "같은 장르·지역
    공연" 피어 매칭)와 `AdvancePerformanceRepository.getRecommendPerformance`(회원 맞춤 추천)도
    `Area` 대신 `Region` 기준으로 바뀌었다. `PerformanceViewMetaData`(UserLog 메타데이터, JSON
    직렬화라 DB 마이그레이션 대상 아님)의 `performanceArea`도 `performanceRegion`으로 바꾸고
    `Region.from(Area)`로 변환해서 담는다. 브랜치 안에서만 존재했던 두 changelog 파일
    (`079-remap-region-to-province-level.sql`, `080-order-payment-method.sql`)을 삭제하고
    `079-fix-api-branch-schema-changes.sql` 하나로 합쳤다(3개 성격의 변경을 섹션 구분 주석으로
    나눠 한 파일에 담음).
  - **왜**: 사용자가 "Area는 KOPIS 데이터 매핑용, 그 외는 전부 Region으로"라고 명확히 선을 그었다
    — `Performance.area`(+ KOPIS 동기화 경로)만 원본 데이터를 정밀하게 보존해야 할 이유가 있고,
    회원 선호 지역·주문/로그 스냅샷·벤치마크 비교군·추천 매칭처럼 "그룹핑/비교/필터링"이 목적인
    나머지 소비처는 애초에 `Region`이 존재하는 이유(원본 세분 값과 필터용 그룹 값을 분리)에 더
    맞는다고 판단했다. 특히 벤치마크(`getPeerPerformanceIds`)·추천(`getRecommendPerformance`)은
    `Area`로 비교하면 비교군/추천 대상이 지나치게 좁아질 수 있어(예: 부산 공연은 부산 공연끼리만
    비교) `Region`으로 바꾼 것이 오히려 개선이다. changelog 파일을 1개로 합친 이유는 사용자
    요청이었고, 이 브랜치가 아직 master에 병합·배포되지 않아(어떤 환경에도 적용된 적이 없어)
    changeset id를 바꿔도 안전하기 때문이다(이미 적용된 changeset의 id를 바꾸면 Liquibase가
    같은 걸 다시 실행하려 든다 — 여기 해당 사항 없음).
  - **어떻게**: `Member`/`OrderMemberSnapshot`/`UserLog` 세 엔티티 모두 `@Column(name=...)` 오버라이드가
    없어 Hibernate 기본 네이밍(필드명 그대로 스네이크케이스)을 따르므로, 필드명만 `area`→`region`으로
    바꾸면 매핑되는 컬럼명도 자동으로 바뀐다 — 그래서 마이그레이션에서 `ALTER TABLE ... RENAME COLUMN
    area TO region`이 정확히 대응된다(`UserLogJdbcRepository`의 raw JDBC INSERT문은 컬럼명이
    자동 매핑되지 않으므로 SQL 문자열 안의 `area`도 직접 `region`으로 고쳤다). 값 자체는 `Area`와
    `Region`이 광주/전남 한 쌍만 빼고 이름이 동일해서(이전 세션에서 `Region.from(Area)`를 그렇게
    설계함), 마이그레이션의 `UPDATE ... SET region = CASE region WHEN 'GWANGJU' THEN
    'GWANGJU_JEONNAM' WHEN 'JEONNAM' THEN 'GWANGJU_JEONNAM' ELSE region END`처럼 옛 `Area` 값
    중 광주/전남 두 케이스만 변환하면 나머지는 그대로 유효한 `Region` 값이 된다(performance.region을
    백필했던 이전 마이그레이션의 풀 `CASE WHEN` 나열과 달리, 여기는 이름이 다른 값이 2개뿐이라
    훨씬 짧다). `getPeerPerformanceIds(genreTypes, Area area, ...)` → `(genreTypes, Region region,
    ...)`로 파라미터 타입을 바꾸고 QueryDSL 조건도 `p.area.eq(area)` → `p.region.eq(region)`으로,
    `getRecommendPerformance`도 `performance.area.eq(member.getArea())` →
    `performance.region.eq(member.getRegion())`으로 바꿨다. 영향받은 테스트
    (`AdminServiceTest`/`MemberJsonRoundTripTest`/`MemberServiceTest`/`PerformanceServiceTest`/
    `UserLogJdbcRepositoryTest`)의 `Area`/`area` 참조도 전부 `Region`/`region`으로 갱신했다 —
    `MemberJsonRoundTripTest`(순수 JSON 라운드트립, DB 불필요)는 로컬에서 실행해 통과 확인,
    `UserLogJdbcRepositoryTest`(DB 필요)는 로컬 Postgres 미기동으로 실행하지 못했다(migration 파일
    자체는 baseline.sql의 실제 컬럼명(`member.area`/`order_member_snapshot.area`/`user_log.area`,
    전부 `VARCHAR(50)`)을 직접 확인하고 작성함).
- (해결됨, task.md 추가 지시) **결제수단 Order 저장 + 공연 전체 예매내역 조회 API 개편**
  - (추가 지시 2번, 결제수단) **어디서**: `payment/entity/Order.java`(+ `080-order-payment-method.sql`),
    `payment/service/PaymentTransactionService.java`(`confirmSuccess`/`confirmSuccessAndNotify`),
    `payment/service/PaymentService.java`(`confirm()`), `payment/service/PaymentWebhookService.java`
    (`handleTransactionPaid`), 신규 `payment/service/PaymentMethodResolutionService.java`,
    `admin/service/AdminOrderService.java`/`admin/repository/AdminRepository.java`/
    `admin/dto/AdminOrderListDto.java`. **무엇을**: `Order.paymentMethod` 컬럼을 신설하고, 결제
    확정 두 경로(사용자 직접 confirm / PortOne webhook Transaction.Paid) 모두에서 PortOne 응답의
    결제수단을 한글 라벨로 변환해 저장하도록 했다. **왜**: 이전에는 결제수단이 DB에 전혀 저장되지
    않아 `AdminOrderService`가 화면을 조회할 때마다 매번 PortOne에 실시간 조회했다 — 관리자
    화면(주문 수가 적음) 하나만 이 방식을 쓸 때는 괜찮았지만, 새로 결제수단을 보여줘야 하는
    창작자용 "공연 전체 예매내역 조회"까지 똑같이 하면 목록 페이지 하나당 최대 10건씩 PortOne을
    호출하게 되어 비용·지연이 부담스러웠다(task.md 추가 지시 2번, 사용자가 "callback이나 메인
    결제 프로세스 흐름에서 portone응답에서 따오는 방식"을 명시적으로 요청). **어떻게**: 결제
    확정 경로가 둘이라 결제수단을 얻는 방법도 다르다 — ①`PaymentService#confirm()`은 PortOne
    `confirmPayment()` 응답(`ConfirmedPaymentSummary`)에 결제수단 필드가 없어(`pgTxId`/`paidAt`만
    있음, PortOne SDK 클래스 직접 확인) `PaymentMethodResolutionService.resolveLabel(paymentId)`로
    한 번 더 조회한다. ②`PaymentWebhookService#handleTransactionPaid`는 이미 `PaidPayment`
    (`Payment.Recognized`의 구현체, `getMethod()` 보유)를 갖고 있어 추가 조회 없이
    `PaymentMethodLabelResolver.describe(paidPayment.getMethod())`만 호출한다. 두 값 모두
    `PaymentTransactionService.confirmSuccess(..., paymentMethod)`에 새 파라미터로 넘겨
    `Order.updatePaymentMethod()`가 저장한다 — 조회 실패로 `null`이 넘어와도 결제 확정 자체는
    막지 않는다(부가 정보). `PaymentMethodResolutionService`를 `PaymentClientService`와 별도
    빈으로 분리한 이유는, `PaymentClientService#getPayment`의 `@CircuitBreaker`가 같은 클래스
    안에서 `this`로 자기 자신을 호출하면(self-invocation) Spring AOP 프록시를 우회해 무력화되기
    때문이다 — 외부 빈에서 호출해야 서킷브레이커가 실제로 적용된다. `AdminOrderService`는
    이제 `order.paymentMethod`가 이미 있으면(이 변경 이후 확정된 신규 주문) PortOne을 호출하지
    않고 그 값을 그대로 쓰고, 없으면(컬럼이 생기기 전 과거 주문) 기존처럼 실시간 조회로
    보충한다(`AdminRepository`의 프로젝션에 `order.paymentMethod` 추가, `AdminOrderListDto`
    생성자가 그 값을 직접 받도록 변경).
    **구현 세부사항**: `Order.updatePaymentMethod(String paymentMethod)`는 `this.paymentMethod
    = paymentMethod`만 하는 단순 세터다(다른 필드와 마찬가지로 도메인 메서드로만 값을 바꾸는
    관례를 따름). `PaymentTransactionService.confirmSuccess`는 시그니처가 `(Long orderId, Long
    authenticatedMemberId, LocalDateTime paidAt, Long amount)` → `(..., Long amount, String
    paymentMethod)`로 파라미터가 하나 늘었고, `confirmSuccessAndNotify`도 동일하게
    `(Long orderId, LocalDateTime paidAt, Long amount, String paymentMethod)`로 늘어 그대로
    `confirmSuccess`에 위임한다. `PaymentMethodResolutionService.resolveLabel(String paymentId)`
    내부는 `paymentId == null`이면 즉시 `null` 반환, 아니면 `paymentClientService.getPayment
    (paymentId)`를 호출해 `Payment.Recognized`면 `PaymentMethodLabelResolver.describe(recognized
    .getMethod())`를, 그 타입이 아니면 `null`을 반환한다. `PaymentRecordNotFoundException`은
    `log.debug`로, 그 외 `RuntimeException`(서킷브레이커 오픈 등)은 `log.warn`으로 남기고 둘 다
    예외를 전파하지 않고 `null`을 반환한다(`PaymentService#confirm()`이 이 결과를 그대로
    `confirmSuccess`에 넘긴다). `PaymentWebhookService#handleTransactionPaid`의 PENDING 분기는
    `paidPayment.getMethod()`(이미 확보한 `Payment.Recognized` 인스턴스)를
    `PaymentMethodLabelResolver.describe()`에 바로 넘길 뿐 PortOne을 다시 호출하지 않는다 — 이
    한 줄이 `confirm()` 경로와의 유일한 차이다. `AdminRepository.getMemberOrderList`의 QueryDSL
    프로젝션은 `order.paymentKey` 다음에 `order.paymentMethod`를 그대로 select 절에 추가해
    `AdminOrderListDto` 생성자의 새 4번째 파라미터로 흘려보낸다.
  - (추가 지시 2번, 예매내역 조회) **정정**: 처음엔 이 필드 확장·정렬·페이지네이션 변경을
    `GET /creator/reservations/{performanceId}/list/{cursorId}`(공연 하나로 좁힌 "공연 전체
    예매+취소 내역 조회", task.md 원래 6-6번 화면)에 적용했었다. 사용자 확인 결과 대상은 그게
    아니라 "이번에 추가된 전체 예매내역 조회" — 즉 이번 세션에서 task.md 1번으로 새로 만든
    `GET /creator/reservations/list/{cursorId}`(공연으로 좁히지 않는 "전체 예매자 통합 목록")였다
    — 그래서 잘못 건드린 `getAllReservationHistory`/`getReservationRows`(공연별 화면)는 원래
    응답 타입(`CreatorReservationListResponse`/`CreatorReservationRowDto`, orderId 커서)으로
    되돌리고, 아래 변경을 `getAllReservationsForCreator`(공연으로 안 좁힌 화면)로 옮겼다. 이
    과정에서 처음에 만들었던(그리고 옮기면서 더 이상 안 쓰게 된) `getReservationRowsForCreator`/
    `CreatorReservationListResponse.forCreatorWide()`/`appliedPerformanceId` 필드는 삭제했다.
    **어디서**: `GET /creator/reservations/list/{cursorId}`(`CreatorController`/`CreatorService`의
    `getAllReservationsForCreator`), `creator/CreatorReservationHistoryResponse.java`/
    `CreatorReservationHistoryRowDto.java`/`ReservationHistorySortOption.java`,
    `payment/repository/OrderAdvanceRepositoryImpl.java`(`getReservationHistoryRowsForCreator`).
    **무엇을**: 응답을 기존 `CreatorReservationListResponse`/`CreatorReservationRowDto`(회차별
    간략 리스트·공연별 전체 내역이 공유하는 타입)와 분리한 전용 타입으로 바꾸고, 결제수단·공연
    날짜까지 남은 일수(D-day)·공연 ID를 응답 필드로 추가했다. 정렬 파라미터 `sort`(4개 중
    1개 — 공연일 가까운순/예매일 최신순/예매일 오래된순(기본값)/공연일 먼순)를 새로 받는다.
    기존에 있던 `performanceId`(선택, 여러 공연 중 하나로 좁힘)·`ticketReceived`(선택) 필터는
    그대로 유지된다. **왜**: 사용자가 준 데이터 명세(공연이름·장소명·공연시간·예매상태·
    예매자이름·매수·좌석타입·전화번호·결제수단·공연 날짜까지 남은 시간·공연id)와 "4가지 독립
    정렬 옵션, 1개만 선택" 요구를 반영했다. **어떻게**: `daysUntilPerformance`는 DB 조회 없이
    `CreatorReservationHistoryRowDto` 생성자가 `enableDate`로 직접 계산한다(기존
    `CreatorReservationRowDto.maskPhone()`과 같은 "DTO 생성자가 원시 프로젝션 값으로 가벼운
    계산을 한다"는 패턴). 정렬은 QueryDSL `OrderSpecifier`를 sort 값에 따라 분기해 조립한다.
    페이지네이션이 문제였다 — 기존 방식은 `cursorId`가 항상 "직전 페이지 마지막 항목의
    orderId"이고 `orderId > cursorId` 조건 + `orderId asc` 정렬로 동작하는데, 이는 정렬 기준이
    orderId 순서와 일치할 때만(기존 유일한 정렬이었던 예매일 오래된순) 정확하다. 공연일 기준
    정렬(enableDate asc/desc)은 orderId 순서와 무관해서, 같은 방식을 그대로 쓰면 페이지를 넘길
    때 이미 본 항목이 다시 나오거나 못 본 항목이 건너뛰어질 수 있었다. 이 문제를 사용자와 상의해
    해결 방향을 정했다 — cursorId의 의미를 "직전 페이지 마지막 항목의 orderId"에서 "지금까지
    건너뛴 개수(offset)"로 바꿔(`.offset(cursorId).limit(11)`), 정렬 기준이 무엇이든 항상 정확하게
    동작하도록 했다(대안이었던 "이 API만 페이지 번호로 전환"/"정렬키+orderId 복합 커서"보다 기존
    URL 계약을 가장 적게 바꾸는 선택). 이 API는 `performanceId`가 선택 필터라 이론상 창작자의
    모든 공연을 한 번에 대상으로 할 수 있지만, `offset` 방식의 일반적 단점(뒷페이지로 갈수록
    스캔량이 느는 것)은 여전히 회차별 간략 리스트 등 다른 화면과 마찬가지로 페이지 크기(10)가
    작아 실질적 영향은 작다고 판단했다. 공연별 화면(`getAllReservationHistory`)이 쓰는
    `CreatorReservationListResponse`는 이제 다시 orderId 커서만 쓴다 — cursorId 의미가 API마다
    다르다는 점은 Swagger 설명에 명시했다.
    **구현 세부사항**: `getReservationHistoryRowsForCreator(creatorId, performanceId, offset,
    ticketReceived, sort)`의 조건절은 `perf.member.id.eq(creatorId)`로 시작하고(다른 창작자의
    performanceId를 넘겨도 AND 조건상 빈 목록만 반환되어 `@IsWriter` 없이도 안전),
    `performanceId != null`이면 `perf.id.eq(performanceId)`를 추가한다. 쿼리는
    `QTicketPurChaseLog`에서 시작해 `log.order`로 `QOrder`, `order.member`로 예매자
    `QMember`("reserveMember"), `order.performance`로 `QPerformance`("perf")를 각각 `join`하고,
    `order.orderId`/`perf.id`/`perf.title`/`perf.venue_name`/`order.enableDate`/
    `order.ticketOrderStatus`/`reserveMember.name`/`reserveMember.phoneNumber`/`order.paymentMethod`
    로 `groupBy`한다(주문 하나가 티켓 타입별로 여러 log 행을 가질 수 있어 `log.count.sum()`으로
    매수를 합산). 정렬은 `switch (resolvedSort)`로 `OrderSpecifier<?>[]`를 고른다 —
    `PERFORMANCE_DATE_ASC`→`{order.enableDate.asc(), order.orderId.asc()}`,
    `PERFORMANCE_DATE_DESC`→`{order.enableDate.desc(), order.orderId.asc()}`(둘 다 orderId를
    안정적인 2차 정렬 기준으로 덧붙임 — enableDate가 같은 행끼리의 순서를 페이지마다 고정시키기
    위함), `BOOKING_DATE_DESC`→`{order.orderId.desc()}`, `BOOKING_DATE_ASC`(기본값, `sort ==
    null`일 때도 이걸로 대체)→`{order.orderId.asc()}`. 페이지네이션은 `long safeOffset = offset
    != null && offset > 0 ? offset : 0L`로 음수/null을 막은 뒤 `.offset(safeOffset).limit(11)`로
    11건을 가져와 `fetched.size() > 10`이면 `hasNext=true`이고 앞 10건만 응답에 담으며, 이때
    `nextCursorId = safeOffset + 10`을 계산해 응답에 실어 보낸다(hasNext=false면 `nextCursorId`는
    null) — 클라이언트는 이 값을 다음 요청의 cursorId에 그대로 넣기만 하면 된다.
- (해결됨, task.md 추가 지시) **정산 단건 조회 DTO 필드 보강 + Region을 시/도 단위로 재구성**
  - (추가 지시 3번) **어디서**: `settlement/dto/SettlementItemDto.java`(창작자용 회차 단건 정산
    조회, `GET /creator/settlement/{performanceId}/{ticketDateId}`가 반환). **무엇을**:
    `performanceId`, `performanceStartDate` 두 필드를 신설 생성자 파라미터로 추가하고
    `SettlementItemDto.from(Settlement)`가 `settlement.getPerformance().getId()`/
    `getStart_date()`로 채우도록 수정. **왜**: 같은 목적(창작자 정산 조회)의 목록 버전
    `CreatorSettlementListDto`(이번 세션 앞서 추가)에는 이미 `performanceId`가 있는데, 이 단건
    버전에는 빠져 있어 프런트가 이 응답만으로 공연 상세로 이동할 수 없었다. `roundDateTime`(정산
    대상 회차 하나의 시각)과 `performanceStartDate`(공연 자체의 개막일)도 서로 다른 개념인데
    한쪽만 있었다 — 오픈런처럼 회차가 여러 달에 걸쳐 계속 생기는 공연은 이 둘이 다를 수 있다.
    **어떻게**: `Settlement`가 이미 `performance` 연관관계를 갖고 있어(`settlement.getPerformance()`)
    새 쿼리 없이 기존 fetch join 결과에서 두 값을 그대로 꺼내 생성자에 추가했다 — DB 조회 추가
    없이 순수 매핑 확장.
  - (추가 지시 1번) **어디서**: `performance/dto/Region.java`(+ 이를 참조하는
    `PerformancePageRequest`/`AdminPerformanceListRequest`/`FavoriteRepositoryAdvance`의 지역
    필터, `079-remap-region-to-province-level.sql` 신규 마이그레이션). **무엇을**: `Region` enum
    값을 8개 광역권(`CAPITAL`/`CHUNGCHEONG`/`YEONGNAM`/`HONAM`/`GANGWON`/`JEJU`/`DAEHAKRO`/`ETC`)
    에서 시/도 단위 16개(`SEOUL`/`INCHEON`/`GYEONGGI`/`DAEJEON`/`SEJONG`/`CHUNGBUK`/`CHUNGNAM`/
    `DAEGU`/`BUSAN`/`ULSAN`/`GYEONGBUK`/`GYEONGNAM`/`GWANGJU_JEONNAM`/`JEONBUK`/`GANGWON`/`JEJU`)
    + `DAEHAKRO` + `ETC`(총 18개)로 재구성하고 `Region.from(Area)` 매핑 분기도 함께 바꿨다. **왜**:
    기존엔 8개 광역권으로만 필터링할 수 있어(예: `region=YEONGNAM`이 부산·대구·울산·경북·경남을
    한 번에 묶어버림) 창작자·관리자·즐겨찾기 화면 모두 개별 시/도 단위로 좁혀볼 방법이 없었다.
    17개 시/도를 그대로 다 넣지 않고 광주광역시+전라남도만 `GWANGJU_JEONNAM` 하나로 합친 이유는,
    광주가 지리적으로 전남에 둘러싸여 있어 사용자 요청에 따라 두 지역을 분리해 보여줄 실익이
    적다고 판단했기 때문이다(나머지 15개 시/도 + `GANGWON`/`JEJU`는 이미 `Area`와 이름이 같은
    값으로 존재해 그대로 뒀다 — "이미 있으면 냅두고" 지시대로). **어떻게**: `Region.from(Area)`를
    광주/전남 두 케이스만 `GWANGJU_JEONNAM`으로 합류시키고 나머지는 전부 동일 이름으로 매핑하는
    switch로 재작성했다. `Performance.region` 컬럼은 `@Enumerated(EnumType.STRING)`이라 기존에
    저장된 문자열(`'CAPITAL'` 등)이 새 enum엔 없는 상수가 되어 조회 시 역직렬화 예외가 나므로,
    `079-remap-region-to-province-level.sql`이 옛 `region` 값이 아니라 같은 행의 `area` 값을
    기준으로 `Region.from(Area)`와 동일한 규칙을 SQL `CASE`로 재구현해 백필한다(041번 changelog가
    area/region을 한글→영문으로 바꿀 때 쓴 것과 같은 방식 — region은 항상 area로부터 파생되는
    값이라 area만 있으면 정확히 복원 가능). `PerformancePageRequest`/`AdminPerformanceListRequest`
    의 Schema 설명 문구("통합 권역 기준")도 새 체계에 맞춰 갱신했고, 옛 그룹 값(`Region.CAPITAL`
    등)을 직접 참조하던 테스트(`RegionTest`/`PerformanceTest`/`AdvancePerformanceRepositoryFilterTest`/
    `FavoriteRepositoryAdvanceTest`)도 새 값으로 갱신했다. `docs/region-country-enum-map.md`(직전
    세션에서 작성)도 "8개 그룹핑"이라는 설명이 더 이상 맞지 않아 함께 갱신했다. 이 변경은
    `region` 필터 파라미터를 쓰는 기존 클라이언트에 대해 breaking change다 — `CAPITAL` 등 옛
    값은 더 이상 유효하지 않다.
- (해결됨, task.md) **창작자 전체 예매자/정산 통합 목록 API + 환불 비율 조회 API/공지-코드 연결 +
  region/area enum 정리**
  - (task.md 1번) `GET /creator/reservations/list/{cursorId}` 신설 — **왜**: 기존
    `GET /creator/reservations/{performanceId}/list/{cursorId}`(및 회차 단건 버전)는 항상
    `performanceId`가 경로에 있어야 호출 가능했다 — 창작자가 공연을 여러 개 운영 중일 때 "지금까지
    들어온 예매를 전부" 보려면 공연 개수만큼 API를 따로따로 호출하고 클라이언트에서 합쳐야 했다.
    **어떻게**: `OrderAdvanceRepositoryImpl.getReservationRows(performanceId, ...)`(기존, 항상
    `order.performance.id.eq(performanceId)`로 시작)를 그대로 두고 그 옆에
    `getReservationRowsForCreator(creatorId, performanceId, ...)`를 새로 추가했다 — 조건절 시작이
    `order.performance.id.eq(performanceId)` 대신 `perf.member.id.eq(creatorId)`이고
    `performanceId`는 null이면 조건에서 아예 빠지는 선택 필터로 바뀐 것이 핵심 차이다. 이 조건이
    창작자 id 하나로 소유권 경계를 이미 강제하므로, 다른 창작자의 performanceId를 넘겨도
    `AND` 조건상 자연히 빈 목록만 반환돼(단일 리소스가 아니라 "내 소유 전체"가 대상이라)
    `@IsWriter` 같은 별도 소유권 검증이 필요 없다. 응답 행이 이제 여러 공연에 걸쳐 섞여 나올 수
    있으므로, 기존 `CreatorReservationRowDto`(원래 `orderId`/`performanceTitle`만 있고
    `performanceId`는 없었음 — 화면이 이미 특정 공연 하나로 좁혀져 있어 굳이 필요 없었기 때문)에
    `performanceId` 필드와 SELECT 절의 `perf.id`, `groupBy`의 `perf.id`를 추가해, 클라이언트가
    한 행이 어느 공연 소속인지 없이는 구분할 수 없는 문제를 없앴다.
  - (task.md 2번) `GET /creator/settlement/list/{cursorId}` 신설 — **왜**: 기존
    `GET /creator/settlement/{performanceId}/{ticketDateId}`는 회차 하나(정산 1건)만 조회
    가능해서, 창작자가 "이번 달 들어온 정산 전체가 얼마씩인지"를 보려면 회차 수만큼 반복 호출해야
    했다. **어떻게**: 관리자용 `SettlementAdminRepository.getList()`(id 내림차순 커서,
    `settlement.id.lt(cursorId==0 ? MAX : cursorId)`)와 똑같은 커서 페이지네이션 골격을 그대로
    가져오되, `BooleanBuilder`의 첫 조건을 `settlement.creator.id.eq(creatorId)`로 바꿔 넣은
    `SettlementAdvanceRepository.getListForCreator()`를 새로 만들었다(`performanceId`/`status`는
    선택이면 `BooleanBuilder.and(...)`로 추가). 응답 DTO는 관리자용 `SettlementListDto`를 그대로
    재사용하지 않고 `CreatorSettlementListDto`를 새로 만들었는데, 이유는 두 화면의 목적이 다르기
    때문이다 — 관리자 목록은 "이 정산이 어느 창작자 것인지"(`creatorId`/`creatorNickName`)가
    핵심 정보지만, 이 화면은 항상 로그인한 창작자 자신의 정산만 보이므로 그 필드는 의미가 없고
    대신 "내가 얼마 받는지"가 핵심이라 `SettlementItemDto`(공연 단건 조회)처럼
    `settlement.getMemo().getTotalSuccessAmount()`/`getFeeAmount()`/`getFinalAmount()`를 생성자에서
    그대로 채워 목록 화면만으로 정산액을 바로 확인할 수 있게 했다.
  - (task.md 3번) `GET /notice/refund-policy` 신설 + 취소/환불 규정 공지와 코드 상수 연결 —
    **왜**: 개선 전에는 환불 비율의 출처가 둘로 쪼개져 있었다. 실제 계산은
    `Order.refundRatePercent()`에 하드코딩된 "관람일 10일 전 100% / 9~7일 90% / 6~3일 80% /
    2~1일 70% / 당일 10%" 분기문과 `isEarlyCancelWithinGracePeriod()`의 24시간/3일 매직넘버가
    맡는 반면, 사용자에게 보여주는 CANCEL_REFUND_PAID 공지의 `Notice.content`는 관리자가
    "관람일 9일~7일 전까지 90% 환불" 같은 문장을 수기로 입력해 둔 것이었다 — 이후 정책이 바뀌어
    `Order`의 숫자를 고쳐도 이미 저장된 `content` 텍스트는 자동으로 따라 바뀌지 않으므로, 실제
    계산과 사용자 안내가 서로 다른 시점에 서로 다른 사람(개발자/관리자)에 의해 갱신되며 조용히
    어긋날 수 있는 구조였다. **어떻게**: 그 표와 매직넘버를 새 `payment.policy.RefundPolicy`
    enum(+ `GRACE_PERIOD_HOURS`/`GRACE_PERIOD_MIN_DAYS_BEFORE_PERFORMANCE` 상수)으로 뽑아내
    `Order.refundRatePercent()`가 `RefundPolicy.resolvePercent(daysUntilPerformance)`를 호출만
    하도록 바꿨다(동작은 그대로 — `OrderTest`의 경계값 테스트 33건 전부 통과 확인). 이 `RefundPolicy`
    하나를 세 곳이 그대로 참조한다: ①실제 환불 계산(`Order.calculateRefundAmount`), ②신규 조회 API
    (`GET /notice/refund-policy` → `NoticeController.getRefundPolicy()` → `NoticeService.
    getRefundPolicy()` → `RefundPolicyResponse.current()`), ③`NoticeService.getCancelRefundNotice()`가
    CANCEL_REFUND_PAID 응답에 자동으로 덧붙이는 안내 문구(`RefundPolicy.describe()`). ③은
    `NoticeResponse`의 필드가 전부 `final`이라 기존 인스턴스를 변형할 수 없으므로,
    `NoticeResponse.withAppendedContent(notice, appendedContent)`가
    `notice.content + "\n\n" + appendedContent`로 새 `NoticeResponse` 인스턴스를 조립해 반환한다
    (DB의 `Notice.content` row는 절대 쓰지 않고 읽기만 함). 이렇게 세 곳이 같은 enum 값만
    가리키게 되어, 정책을 바꿀 때 `RefundPolicy` 한 곳만 고치면 계산과 안내 문구가 함께 갱신된다.
    관리자는 이제 이 표를 직접 입력할 필요 없이 안내문 텍스트만 관리하면 된다(기존에 이미 수기로
    표를 넣어둔 공지는 중복으로 보일 수 있어 운영 측에서 본문 정리가 필요 — 코드로 자동화할 수
    없는 부분). `GET /notice/refund-policy`는 로그인 여부와 무관한 정적 정책 조회라
    `SecurityConfig.freePath`/`JwtAuthPathPolicy.FREE_PASS_PATH` 양쪽에 등록했다(둘 중 하나만
    열면 다른 쪽에서 막힌다 — `SecurityConfigFreePathConsistencyTest` 참고).
  - (task.md 4번) region/area 관련 enum 정리 — **왜**: `Area.fromKoreanName()`이 모르는 지역명에
    `IllegalArgumentException`을 던지면 잡아서 `ETC`로 폴백하는 try-catch 블록이
    `Performance.resolveArea(String)`와 `PerformanceJdbcRepository.resolveArea(String)` 두
    클래스에 로그 메시지("Unknown area name from KOPIS: {}")까지 토씨 하나 안 틀리고 그대로
    중복돼 있었다(KOPIS 배치가 새 지역 코드를 내려줄 때마다 두 곳을 동시에 고쳐야 하는 구조).
    **어떻게**: 이 폴백 로직 자체를 `Area.resolveFromKoreanName(String)`이라는 새 static 메서드로
    `Area` enum 안으로 옮기고, 두 호출부는 `Area.resolveFromKoreanName(...)` 한 줄만 부르도록
    바꿨다. `fromKoreanName()`은 지우지 않고 그대로 뒀다 — 예외를 던지는 계약을 `AreaTest`가 이미
    검증 중이기도 하지만, 더 중요하게는 "모르면 무조건 ETC로 넘어가도 되는 호출자"(KOPIS 배치처럼
    지역 하나가 틀렸다고 전체를 실패시키면 안 되는 이관성-우선 상황)와 "모르면 실패해야 하는
    호출자"(예: 관리자가 직접 값을 입력하는 화면이 생긴다면 오타를 조용히 ETC로 흘려보내면 안 됨)가
    본질적으로 다른 요구라, 엄격한 버전(`fromKoreanName`)과 관대한 버전(`resolveFromKoreanName`)을
    둘 다 남겨 각자 필요한 쪽을 고르게 했다 — 현재 프로덕션 호출자는 전부 후자(KOPIS 동기화 경로)뿐이라
    `fromKoreanName`을 직접 호출하는 곳은 더 이상 없다(테스트 제외). 각 클래스에서 이제 쓰이지
    않게 된 `@Slf4j`/로거도 함께 정리했다.
- (해결됨, task.md) **appversion의 version을 semver로 전환 + 주문/결제 응답에 할인 스냅샷·금액
  정보 보강**
  - (task.md 1번) `AppVersion.version`(`NUMERIC(10,2)` 자동 +0.01 증가 방식)을 관리자가 직접
    입력하는 semver(`MAJOR.MINOR.PATCH`)로 교체 — `SemVer`(신규, 형식 검증 + 파싱) 값타입을
    추가하고 `AppVersion`은 각 자리를 `version_major`/`version_minor`/`version_patch` 정수
    3컬럼으로 저장한다(문자열로 저장하면 "2.9.0" vs "2.10.0"처럼 자릿수가 다른 버전의 대소
    비교가 사전식 비교로 어긋나기 때문 — "숫자값 기반으로 처리한다"는 지시). 같은 플랫폼 안에서
    유일해야 하므로 `AppVersionService.registerVersion()`이 저장 전에
    `existsByPlatformAndVersionMajorAndVersionMinorAndVersionPatch`로 막고, DB
    `UNIQUE(platform, version_major, version_minor, version_patch)` 제약(엔티티
    `@Table(uniqueConstraints=...)` + `078-app-version-semver.sql`)이 최종 방어선이다. 기존
    `NUMERIC(10,2)` 값은 정수부→major, 소수 두 자리→minor, patch=0으로 기계적으로 백필했다.
    `AppVersionResponse.version`도 `BigDecimal`에서 `"1.2.3"` 형태의 `String`으로 바뀌었다 —
    `Notice`는 `AppVersion`을 id로만 참조하므로 이 변경과 무관. `docs/APP_VERSION_FLOW.md` §4 갱신.
  - (task.md 2번) `OrderListDto`에 `discountName` 필드 추가 — `Order.appliedDiscountName`(신규
    스냅샷 컬럼, `077-order-applied-discount-name.sql`)에 주문 생성 시점의 할인 이름을 복제해
    둔다. `Discount`는 창작자가 언제든 이름을 바꾸거나 삭제할 수 있는 살아있는 데이터라 discount
    id 자체는 여전히 저장하지 않는다(`appliedDiscountType`/`appliedDiscountValue`와 동일한
    스냅샷 원칙). `TicketOrderTransactionService.createOrderAndDeduct` →
    `Order.applyDiscountSnapshot(type, value, name)` 3-인자로 확장.
  - (task.md 3번) `PaymentConfirmResponse`에 `orderId`/`paidAmount`/`discountAmount` 추가 —
    discount id는 이미 Order에 스냅샷 형태로 저장 중이므로 스킵. SUCCESS 응답은
    `order.getPaidAmount()`/`order.resolveDiscountAmount()`를 그대로 담고, FAIL 응답은 실제
    결제가 완결되지 않았고 DB FAIL 전환 자체도 `Transaction.Cancelled` 웹훅에 위임하는 구조라
    금액은 0으로 내려간다.
  - (task.md 4번) 할인 최대 4개 제한은 코드 확인 결과 이미 등록(register) 시점에 검증되고
    있었다 — `PerformanceRegisterService.register()`가 오픈런·비오픈런 두 분기 모두
    `TicketAccountService.createTicketAccountsWithSeats()` → `saveDiscounts()`를 거치는데, 여기서
    `discounts.size() > Discount.MAX_COUNT`(=4)를 이미 검증한다(`TicketAccountServiceDiscountTest`
    기존 커버). 새로 추가한 코드는 없음 — task.md의 "추가" 지시는 이미 이전 세션에서 반영된
    상태였다.
- (해결됨, task.md) **KG이니시스 API를 직접 호출하는 엔드포인트를 컨트롤러 단에서 임시로 막고,
  대신 creator의 businessAuthCompleted를 true로 고정해 관련 기능(공연 등록 등)은 그대로 쓸 수 있게
  함** — KG이니시스 계약/심사 사정으로 계좌인증(acctchk)·AML "정보등록"·"지급요청" API를 당분간 실제로
  쓸 수 없어졌다.
  - 새 `IniServiceAvailabilityGuard.assertAvailable()`(항상
    `IniServiceTemporarilyDisabledException` → 503)을 `BusinessAuthController#submit`/`#update`/
    `#confirmVerification`, `AdminController#requestSettlementPgTransfer` 4개 컨트롤러 엔드포인트
    진입부에 추가해 KG이니시스 HTTP 호출은커녕 그 앞뒤 DB 조회/저장까지 전부 생략하게 했다(getMine처럼
    순수 조회인 엔드포인트는 막지 않음).
  - **(추가 조치)** 처음엔 컨트롤러 4곳만 막았는데, 회원 탈퇴 시 이니시스 AML 파트너 아카이브
    (`PlatformPartnerClientService#archivePartner`, `RabbitMqManager.processMemberEvent` DELETE
    분기)와 본인인증 재인증 파트너 연락처 재동기화(`BusinessAuthService#resyncPartnerContactInfo`,
    outbox 소비 경로)처럼 컨트롤러가 아니라 MQ 컨슈머가 트리거하는 저빈도 백그라운드 경로는 그때
    막히지 않았다 — 이 두 경로도 막아달라는 후속 요청으로, `PlatformPartnerClientService`의
    `registerPartnerIfAbsent`/`updatePartner`가 공유하는 private `upsert()`와 `archivePartner()`
    맨 위, `PlatformTransferClientService#createManualTransfer`(정산 지급요청 DLQ 재시도 경로도
    같이 막힘) 맨 위에도 같은 가드를 추가했다 — 서비스 계층 한 곳만 막으면 그 메서드를 부르는 모든
    경로(컨트롤러든 MQ 컨슈머든)가 함께 막히므로, 컨트롤러 쪽 가드와는 이중 방어 관계가 됐다. 회귀
    테스트는 `PlatformPartnerClientServiceGuardTest`(신규)/`PlatformTransferClientServiceTest`의
    `TemporaryDisableGuardTests`(신규 Nested).
  - 서비스/도메인 로직(파트너 등록/수정/삭제, 지급요청 자체의 필드 매핑·에러 처리)은 전혀 건드리지
    않았다 — 되돌릴 때는 위 지점들의 가드 호출만 지우면 된다.
  - `application-dev.yaml`/`docker-compose.yml`의 `INICIS_AML_MID`/`INICIS_AML_API_KEY`/
    `INICIS_ACCTCHK_MID`에 빈 문자열 기본값(`${VAR:}`)을 줘서, 실제 배포 환경에서 이 값들을 더 이상
    설정하지 않아도 앱이 정상 기동하게 했다(컨트롤러 가드가 실제 호출 전에 항상 먼저 막으므로 값이
    비어 있어도 안전).
  - `Member.businessAuthCompleted` 기본값을 `false`→`true`로 바꾸고(신규 회원), 기존 creator는
    `076-business-auth-completed-temp-true.sql`(컬럼 DEFAULT도 TRUE로 변경)로 일괄 채웠다. 본인인증
    재인증으로 실명이 바뀌면 이 값을 되돌리던 `Member.resetBusinessAuthCompleted()`도 이 기간 동안은
    no-op으로 바꿨다 — 되돌리면 막혀 있는 재제출 절차로는 다시 true로 만들 방법이 없어 영구히 막히기
    때문. 회귀 테스트는 `MemberBusinessAuthCompletedTest`(신규).
  - **정산 배치 생성 로직(`SettlementCreationService`), 기존 주문/결제 프로세스처럼 KG이니시스를
    직접 호출하지 않는 조회·생성 로직은 이 조치와 무관하게 그대로 둠**(task.md 2번) — 정산 row
    생성·조회, 결제 확인/취소/웹훅 전부 평소대로 동작한다.
  - KG이니시스 API를 다시 열 때 되돌려야 할 것: `IniServiceAvailabilityGuard.assertAvailable()`
    호출부 6곳(컨트롤러 4곳 + `PlatformPartnerClientService`의 `upsert()`/`archivePartner()` +
    `PlatformTransferClientService#createManualTransfer`) 전부 가드 호출 제거,
    `application-dev.yaml`/`docker-compose.yml`의 MID/API KEY를 실제 발급값으로 채움,
    `Member.businessAuthCompleted` 기본값과 `resetBusinessAuthCompleted()`를 원래 동작으로 복원
    (기존 creator 값을 다시 false로 되돌릴지는 그때 별도 판단 필요 — `071-...` changeset은 되돌리지
    않는다).
  - **(2026-11-27, feat/settlement) 정산 지급요청 연동 테스트 경로 — 테스트 후 삭제할 것**: 인증 없는
    `POST /api/v1/settlement-test/transfer-request`(테스트 정산 즉시 생성 — SettlementTestSupportService도 함께 삭제)·
    `GET /api/v1/settlement-test/{id}`, 계좌인증을 건너뛴 입점 등록
    `POST|GET /api/v1/settlement-test/partner`(참고 회원 5번 고정)(SettlementTransferTestController, BusinessAuthService의
    `registerPartnerSkippingAccountVerificationForTest`/`getPartnerSummaryForTest`도 함께 삭제, 대상은 참고 회원 5번 고정,
    `settlement.test-endpoint-enabled`/`SETTLEMENT_TEST_ENDPOINT_ENABLED` 기본 false). 실제 이니시스 지급요청이 나가므로 테스트할
    때만 켜고, 끝나면 KOPIS 테스트 경로처럼 컨트롤러·테스트·SecurityConfig/JwtAuthPathPolicy free pass·설정·환경변수를 지운다.
  - **(2026-11-27, feat/settlement) 계좌 인증 엔드포인트 외 가드 제거** — `AdminController#requestSettlementPgTransfer`,
    `PlatformTransferClientService`(지급요청·송금결과), `PlatformPartnerClientService`(정보등록 upsert·탈퇴 표시)의
    가드 호출을 지웠다. `BusinessAuthController` 3곳(계좌인증 acctchk 진입점)은 아직 가드를 유지한다 — 그래서 신규
    창작자는 앱에서 정보등록까지 도달하지 못하고, 이니시스 지급요청은 정보등록된 서브몰에만 나가므로 그런 창작자의
    지급요청은 거절될 수 있다. 배포 환경 `INICIS_AML_MID`/`INICIS_AML_API_KEY` 실제 값 설정도 필요하다.
- (해결됨, task.md) **예매자(buyer) 정보를 `TicketPurchaseRequest`/`Order`에 추가해 결제하는 member
  본인과 구분함** — 결제 화면이 고지하는 "실제 관람하실 분의 정보"를 담을 자리가 요청 스키마에 없어
  PortOne 결제 요청에만 실리던 문제, 그리고 관리자 조회(`AdminOrderDetailResponse`/`AdminOrderListDto`)의
  `buyerName`/`buyerEmail`/`buyerPhoneNumber`가 실제로는 예매자가 아니라 결제한 member 본인 값이었던
  문제를 함께 고쳤다.
  - `TicketPurchaseRequest`에 `isBuyerInfoProvided`(Boolean) 플래그와
    `buyerName`/`buyerBirthDate`/`buyerEmail`/`buyerPhoneNumber` 4개 필드 추가, `Order`에 동일한
    4개 컬럼(`075-order-buyer-info.sql`, `buyer_phone_number`는 member와 동일하게
    `PhoneNumberConverter`로 암호화) 추가. `TicketOrderTransactionService.applyBuyerInfo`가
    `isBuyerInfoProvided=true`면 요청의 4개 필드를 그대로, `false`/`null`이면(요청에 값이 섞여
    있어도 무시) 4개 필드 모두 결제하는 member 본인 정보로 채운다. `true`인데 4개 필드 중
    하나라도 비어 있으면 `TicketException`(400)으로 거부한다(반쪽짜리 예매자 정보는 허용하지 않음).
  - `Order.resolveBuyerName()` 등 4종이 `resolveDiscountAmount()`와 동일한 과거-데이터 보정
    패턴으로, 이 컬럼이 생기기 전(과거) 주문은 결제한 member 본인 정보로 대체해 반환한다.
    `AdminOrderDetailResponse.of`/`AdminRepository.getMemberOrderList`/`OrderAdvanceRepositoryImpl`
    (`OrderListDto`)를 전부 `order.getMember()` 대신 이 예매자 정보를 쓰도록 바꿨다 — 단,
    `buyerBirthDate`는 member가 생년월일을 year/month/day로 나눠 저장해 DB 쿼리 단계에서 바로
    합칠 수 없어 목록 조회는 과거 주문에 한해 null로 남는다(discountAmount의 `coalesce(0)` 트레이드오프와
    동일선상 — 정확한 보정은 단건 조회만 지원).
  - QueryDSL `StringExpression.coalesce(String)`에 Java `null`(member 본인 정보가 비어 있는 경우)을
    그대로 넘기면 상수 래핑 과정에서 NPE가 난다 — `OrderAdvanceRepositoryImpl.coalesceBuyerField()`로
    null이면 coalesce 자체를 생략하는 가드를 추가했다.
  - `docs/TICKET_PURCHASE_FLOW_DEV.md` §1-2(신규)/§1 다이어그램, `docs/TICKET_PURCHASE_FLOW_GUIDE.md`
    §1 갱신.
- (해결됨, task.md 7~8번) **PENDING 주문 고객 직접 취소를 롤백함 + 취소 예상 금액 캐시 재조회 시
  갱신 동작을 명시적으로 문서화·테스트함**
  - (task.md 7번) `PaymentService.cancelPayment`의 §1 상태 가드에서 `status == PENDING`을 별도
    분기해 `PendingOrderCancellationService.tryExpirePendingOrder`에 위임하던 코드를 제거했다 —
    이제 PENDING도 FAIL/CANCEL과 동일하게 "결제 확인이 완료된 주문만 취소할 수 있습니다" 예외로
    즉시 막힌다("승인 처리 기능은 SUCCESS 처리 주문만 가능하게" 지시대로). `PendingOrderCancellationService`
    필드·생성자 주입·import를 `PaymentService`에서 완전히 제거했다(다른 곳에서 더 쓰지 않아
    미사용 필드로 남기지 않음) — 그 클래스 자체와 배치/큐 컨슈머 경로, 관리자 콘솔의 PENDING 전용
    취소 API(`POST /admin/order/{orderId}/cancel`)는 이 롤백과 무관하게 그대로 남아 있다. PENDING
    주문을 목록에서 *조회*하는 기능(`OrderListFilter.PENDING`)은 롤백 대상이 아니라 그대로 유지된다
    — "취소처리"만 롤백 대상이었다. `docs/TICKET_PURCHASE_FLOW_DEV.md` §3/§3-0/§8-5/§8-6 갱신.
  - (task.md 8번) 코드 확인 결과 이미 의도대로 동작하고 있었다 — `TicketOrderCacheService.setCancelPreview`가
    Redis `SET`(조건부 NX/XX 아님, 무조건 덮어쓰기)을 쓰므로, 소비(GET+DEL) 전에 같은 paymentId로
    `previewCancelAmount`를 다시 호출하면 새로 계산된 값이 기존 캐시를 자동으로 덮어쓰고 TTL도
    다시 10분으로 시작된다. 새 로직을 추가한 게 아니라, 이 동작을 Javadoc에 명시하고
    `TicketOrderCacheServiceTest`(신규, 실제 Redis 연동)에 "두 번 캐싱하면 나중 값이 소비된다"/
    "TTL이 재조회 시 다시 시작된다" 테스트를 추가해 검증했다.
- (해결됨, task.md 1~6번) **소비자 직접 취소 플로우에 취소 예상 금액 GET 조회 + Redis 캐싱 단계를
  추가함** — 결제 확인(confirm) 플로우가 구매 성공 시점에 발급한 세션 토큰을 confirm 시점에 GET+DEL로
  소비하는 것과 대칭으로, `GET /order/ticket/{paymentId}/cancel-amount`
  (`PaymentService.previewCancelAmount`)가 §9 환불 정책으로 예상 취소 금액을 계산해
  `order:cancel:{paymentId}`(TTL 10분)에 캐싱하고, `POST /order/ticket/cancel`이 그 값을 GET+DEL로
  소비해 그대로 쓴다 — 취소 처리 시점에 다시 계산하지 않으므로 조회 화면에 노출한 금액과 실제 처리되는
  금액이 항상 일치한다. 클라이언트가 요청 본문에 넣어 보내는 `amount`/`currentCancelableAmount`는 이제
  이 경로에서 참고되지 않는다(캐시가 없으면 즉시 예외). 관리자 대행 환불(`adminCancelPayment`)은
  이 캐시를 거치지 않고 여전히 취소 처리 시점에 직접 재계산한다 — task.md 4번 지시(소비자가 직접
  취소를 요청하는 API 단계에서만 적용)에 따른 의도적 범위 제한. 구현은
  `PaymentTransactionService#calculateExpectedCancelAmount`/`#assertCancellable`(기존
  `validateForCancel`에서 금액 무관 검증만 추출), `TicketOrderCacheService#setCancelPreview`/
  `#getAndDeleteCancelPreview`, `CancelAmountPreview`/`CancelAmountPreviewResponse`. 자세한 흐름은
  `docs/TICKET_PURCHASE_FLOW_DEV.md` §3/§3-1/§8-3/§8-4 참고.
  - (task.md 5번) 캐싱되는 `CancelAmountPreview`에 조회한 회원 id(`memberId`)도 함께 담아 Redis에
    저장한다 — `PaymentService.cancelPayment`가 캐시를 소비한 직후, 그 값의 `memberId`가 지금 취소를
    요청한 인증된 회원과 일치하는지 검증한다(다르면 `TicketException`). DB 기반 소유권 검증
    (`assertCancellable`의 `validateMember`)과는 별개로 Redis에 저장된 값 자체로도 재확인하는
    절차다 — request의 `paymentId`("결제 취소선")는 기존처럼 Redis 캐시 키로 그대로 쓴다(새 필드를
    추가하지 않았다).
  - (task.md 6번) `assertCancellable`(§ 위 항목, `validateForCancel`/`calculateExpectedCancelAmount`가
    공유)에 취소 가능 여부 게이트를 추가함 — 주문이 이미 티켓 수령 처리됐거나(`Order.ticketReceived`,
    `markTicketReceived()`로만 true가 되며 불가역) 공연이 이미 시작됐으면(`now >= Order.enableDate`)
    취소 자체를 막는다(`TicketException`). 두 경로(소비자 GET 조회/취소, 관리자 대행 환불) 모두에
    공통 적용된다 — 이 항목만은 task.md 4번의 "소비자 전용" 범위 제한과 무관하게, `assertCancellable`을
    공유하는 모든 취소 경로에 적용되는 일반 규칙으로 구현했다. `enableDate`가 없는(ticketDate 스냅샷
    없는) 예외적 주문은 판단 근거가 없어 막지 않는다 — `calculateRefundAmount`의 기존 "정책 계산 불가
    시 100% 환불" 처리와 같은 보수적 기본값 취지.
- (해결됨) 주문 상태 변경 락을 `OrderStatusLock`(JVM 메모리 락, 키 = orderId)으로 통일하고, 상태 전이를
  조건부 UPDATE(`OrderRepository.updateStatusIfCurrent`)로 바꿨다. 인스턴스를 2대 이상으로 늘리면 이 락은
  인스턴스 사이를 막지 못하므로 그때는 분산락으로 되돌릴 것(조건부 UPDATE가 최종 방어선으로 남는다).
  아래는 당시 기록: **`order:lock:{...}` 분산락이 문서 주장과 달리 실제로는 두 개의 다른 키로
  쪼개져 있음**: `docs/TICKET_PURCHASE_FLOW_DEV.md` §7-1 등 여러 곳이 "confirm/cancel/webhook/배치
  네 경로가 `order:lock:{orderId}`라는 완전히 동일한 키를 공유해 동시 진입을 막는다"고 명시하지만,
  실제로는 `PaymentService.confirm()`/`cancelPayment()`는 `@DistributedLock(key = "#request.paymentId",
  prefix = ORDER_LOCK_PREFIX)`로 **paymentId** 기준 키를 쓰고, `adminCancelPayment()`/
  `PaymentWebhookService`/`PendingOrderCancellationService`/배치는 `ORDER_LOCK_PREFIX + orderId`로
  **orderId** 기준 키를 쓴다 — 같은 주문이라도 문자열이 다르므로(예: `order:lock:order-ab12cd...`
  vs `order:lock:5`) Redisson 입장에서는 서로 다른 락이다. `confirm()`↔`cancelPayment()`끼리는 둘 다
  paymentId를 쓰므로 실제로 서로 직렬화된다(한때 이 사실을 근거로 PENDING 주문 취소를
  `cancelPayment()`에 위임한 적이 있었으나, 이후 task.md 7번 지시로 그 위임 자체가 롤백됐다 — 아래
  참고. 그 위임이 있던 동안에도 이 안전성 판단 자체는 유효했었다는 히스토리 메모로 남겨둔다), 그 외
  조합(confirm/cancelPayment ↔ webhook/배치/관리자환불)은
  이 락으로는 서로를 막지 못한다. 지금까지 큰 사고가 없었던 건 각 경로 내부의 상태 재확인
  (`getOrderStatus`로 PENDING/SUCCESS 등 재검증) 등 다른 방어선 덕분일 가능성이 높지만, 문서가 주장하는
  "락 하나로 네 경로 전부 직렬화"는 사실이 아니다. 두 프리픽스를 하나로 통일(예: 전부 orderId 기준으로
  바꾸고 confirm/cancelPayment는 SpEL에서 orderId를 먼저 조회하도록 수정)하거나, 최소한 문서의
  "완전히 동일한 키" 서술을 정정해야 한다.

- (해결됨, 후속 확인 필요) 창작자 파트너 등록을 PortOne 플랫폼 파트너 API에서 KG이니시스 AML
  "정보등록"(`POST /rest/api/openmall/upsert`, SDK 없이 HTTP)으로 교체함 — 코드 구조와 필드 매핑
  근거는 `docs/SETTLEMENT_FLOW.md` "KG이니시스 연동 — 정산 파트너 등록 + 지급요청" 절(필드 매핑/
  userHash 생성/에러 처리 하위 섹션) 참고, 구현은 `PlatformPartnerClientService`/`IniAmlPartnerClient`/
  `IniAmlConfig`.
  - **(해결됨) 트레이드오프였던 계좌 실소유주(예금주) 확인 공백을 메움** — 한동안 PortOne
    `AccountClient`처럼 "생년월일로 조회한 실제 예금주명 == 요청한 예금주명"을 대조해주는 API가
    이니시스 "정보등록"에는 없어 검증 없이 이관된 상태였다. 이후 KG이니시스 계좌인증서비스(acctchk,
    https://manual.inicis.com/sa/acctchk.html)를 "정보등록" 앞단에 추가해 이 검증을 복원했다 — creator
    가 제출한 계좌번호/은행코드/생년월일과 본인인증된 실명이 실제로 일치하는지 확인해야만 그제서야
    저장/"정보등록"이 진행된다. 이 백엔드는 STEP3(결과조회 요청)/STEP4(결과조회 응답)만 담당하고,
    STEP1(계좌인증 요청 팝업)/STEP2(팝업 인증 진행·결과 수신)는 프론트엔드/앱이 자체적으로 처리한다
    (의도적 범위 축소). 자세한 설계는 `docs/BUSINESS_AUTH_ACCOUNT_VERIFICATION_DEV.md` 참고, 구현은
    `IniAcctChkClient`/`IniAcctChkConfig`/`AccountVerificationRedisService`/`BusinessAuthService`.
    - **매뉴얼만으로 아직 확정 못 하고 가정한 값**: `iniAcctChk.mid`가 `iniAml`(AML 정보등록)과 같은
      값인지 별도 발급인지, `reqSvcCd="02"`(실명조회) 선택이 맞는지(프론트엔드/앱이 STEP1을 구현할 때
      확인 필요) — 전부 이니시스 기술지원 확인 필요.
  - **(해결됨) 정산 수기이체도 이니시스로 마저 교체함** — `PlatformTransferClientService`(구 PortOne
    `TransferClient` 사용)를 이니시스 "지급요청"(`POST /rest/api/openmall/payreq`)으로 완전히
    교체했다(task.md 1번/3번) — 정산 관련 PortOne 연동은 이제 하나도 남지 않았다. 구현은
    `IniPayReqClient`/`IniPayReqApiException`, DB 컬럼 `portone_transfer_id`→`transfer_id` rename은
    `073-settlement-inicis-payreq-and-pg-fee.sql`. 자세한 필드 매핑·미확정 가정값(clService 등)은
    `docs/SETTLEMENT_FLOW.md` "지급요청" 절 참고. 관리자 수동 "PG사로 정산요청" 버튼
    (`SettlementAdminService.requestPgTransfer`)도 이제 PG사가 확정됐으므로 스텁을 걷어내고
    `SettlementTransferService.transfer`를 재사용하도록 실제로 연결했다.
    - **(해결됨, 후속 요구사항 변경) 지급요청 자동 발행을 껐음** — 처음 교체할 때는 정산 생성
      배치가 만든 정산 id마다 MQ로 이벤트를 발행해 컨슈머가 곧바로 지급요청까지 자동으로 보내도록
      구현했으나, 이후 "정산 생성만 자동으로 두고 지급요청은 관리자가 건별로 수동 트리거하게
      바꿔달라"는 요구사항이 들어와 `SettlementChunkWriter`의 자동 MQ 발행을 제거했다. 관리자 버튼
      (`SettlementAdminService.requestPgTransfer`)은 이미 있었으므로 그게 그대로 유일한 트리거
      경로가 됐다. 당시엔 outbox 이벤트 타입(`OutboxEventType.SETTLEMENT_TRANSFER`)/`RabbitMqManager`의
      소비 분기를 `InboxEventService.retry()`(DLQ 재시도) 호환을 위해 지우지 않고 남겨뒀으나,
      정산 시스템이 실제로 운영에 쓰인 적이 없어 과거 발행된 이벤트가 전혀 존재하지 않는다는 점이
      확인되어 이후 그 MQ 잔재 전체(타입/소비 분기/재실행 허용 목록)를 코드에서 완전히 제거했다.
      자세한 내용은 `docs/SETTLEMENT_FLOW.md` 참고.
    - **(해결됨, task.md) 지급요청 X-Request-ID를 정산 id 기준으로 결정적으로 만들어 이니시스 쪽
      멱등성을 확보함** — 예전에는 `IniPayReqClient`가 호출마다 `UUID.randomUUID()`로 새
      `X-Request-ID`를 발급해서, 배치 재시도/DLQ 재실행/관리자 재클릭으로 같은 정산의 지급요청이
      다시 호출돼도 이니시스 입장에서는 항상 "새 요청"이라 실제로 이체가 중복 등록될 위험이 있었다.
      `PlatformTransferClientService`가 `"settlement-transfer-" + settlement.getId()`로 결정적인
      `requestId`를 만들어 `IniPayReqClient.payReq(command, requestId)`에 넘기도록 바꿔, 같은 정산
      건은 항상 같은 `X-Request-ID`를 쓰게 했다 — 이니시스가 그 중복 접수를 `EH06`으로 거절해준다.
      `IniPayReqClient`는 `EH06`을 일반 실패와 구분해 새 `IniPayReqDuplicateRequestException`으로
      던지고, `PlatformTransferClientService.createManualTransfer`가
      `catch (IniPayReqDuplicateRequestException e)`를 더 넓은 `catch (IniPayReqApiException e)`보다
      먼저 둬서 이를 실패로 전파하지 않고 그 `requestId`를 그대로 반환한다(멱등 흡수) — 호출부
      (`SettlementTransferService.transfer`)는 정상 성공 경로(`Settlement.markSuccess`)를 그대로
      탄다. 이 메서드는 `RabbitMqManager.dispatchOutboxEventType`(라이브 소비)이나
      `RabbitMqManager.retryOutboxEvent`(`InboxEventService.retry`가 부르는 DLQ 수동 재실행) 안에서
      호출되는데, 이 둘 다 안쪽 `processByType` 호출이 예외 없이 끝나면 그 즉시
      `inboxEventRepository.markDone(eventId)`를 호출한다 — 즉 EH06을 예외로 전파하지 않고 여기서
      흡수하는 것 자체가 "inbox가 아직 처리 미완료(FAILED) 상태였더라도, 이 흡수 덕분에 정상 반환이
      되어 DONE으로 마킹되고 다음으로 넘어간다"는 동작을 만든다. 구현은 `IniPayReqClient`/
      `PlatformTransferClientService`/`IniPayReqDuplicateRequestException`, 테스트는
      `IniPayReqClientTest`/`PlatformTransferClientServiceTest`(신규). 자세한 내용은
      `docs/SETTLEMENT_FLOW.md` "지급요청" 절 참고.
    - **(미해결) 서킷브레이커가 지급요청 실패를 사실상 못 잡음**: `PlatformTransferClientService
      .createManualTransfer`에 `@CircuitBreaker(PORTONE_CIRCUIT_BREAKER)`를 그대로 재사용했지만,
      `PaymentCircuitBreakerConfig`가 `recordExceptions(PgProviderFailureException.class)`로 실패
      집계 대상을 그 타입 하나로 좁혀놔서 `PlatformTransferException`/`IniPayReqApiException`은
      집계되지 않는다 — 즉 이니시스 지급요청이 반복 실패해도 이 서킷은 열리지 않는다. 구 PortOne
      `PlatformTransferException` 시절부터 있던 기존 한계라 이번 교체에서 새로 만든 문제는 아니지만,
      손대지 않고 그대로 넘어갔다. 필요하면 `recordExceptions`에 `PlatformTransferException`을
      추가하거나 정산 이체 전용 서킷브레이커를 새로 판다(`docs/SETTLEMENT_FLOW.md` "지급요청" 절의
      주의 콜아웃 참고).
  - (해결됨) userHash 스펙 확정: SHA-256, `YYYYMMDD` + idMerchant + base64 Decode(noAcct) +
    X-API-KEY, 구분자 없음. 이 공식이 계좌번호를 요구하므로, 회원탈퇴 삭제(`svcDmlCd=DEL`,
    `PlatformPartnerClientService.archivePartner`)도 `BusinessAuthRepository.findAllByMemberId`
    /`MemberAdvanceRepository.findById`로 (soft-delete/상태전이된) `BusinessAuth`/`Member`를 다시
    조회해 계좌번호·은행코드·대표자명·예금주명·연락처·생년월일을 전부 채우도록 고쳤다 —
    `MemberService.delete()`가 둘 다 hard-delete가 아니라 상태전이/soft-delete만 하고 행을 남겨두므로
    조회 가능. 상호명(`nmComp`)만은 `BusinessAuth`/`Member` 어디에도 저장하지 않는 값이라 여전히
    `null`로 보낸다.
  - **매뉴얼만으로 아직 확정 못 하고 가정한 값**: clId("2" 서브몰), svcType("REQ" 지급), 회원탈퇴
    삭제(DEL)에 상호명(nmComp)까지 필요한지(현재는 위 사유로 `null`), `SAVINGS_BANK` → "050
    바로저축은행" 코드 매핑, 스테이징 도메인(매뉴얼에 비공개) — 전부 이니시스 기술지원 확인 필요.
- 플랫폼 과세 타입 별 차이 문의 필요
- dlx메세지 기록하는거 핸들링 어떻게 할지를 생각해봐야됨.
- 플랫폼 수수료는 결제수단마다 달리질거같음.--->일단은 단일로.
- (task.md 2번, 신규) PG(결제대행) 수수료율도 플랫폼 수수료와 동일하게 결제수단 구분 없이 단일값으로
  우선 반영함(`pg.fee-rate-percent`, 실제 요율은 미정이라 기본값 0) — `SettlementOrderAggDto`/
  `SettlementCreationService`/`SettlementMemo` 참고. 결제수단별로 나뉘게 되면 위 플랫폼 수수료
  항목과 함께 재검토 필요.
  - **(해결됨) 창작자용 "예매 내역 요약" 미리보기에도 동일하게 반영함** — `Settlement` 생성 로직에만
    PG 수수료를 추가하고 `GET /creator/reservations/{performanceId}/{ticketDateId}`
    (`ReservationOrderAggDto`/`ReservationSessionSummaryDto`)는 그대로 둔 채 넘어갔더니, 창작자가
    미리 보는 "최종 정산 금액"과 실제 배치가 만드는 `Settlement.settlementAmount`가 PG 수수료만큼
    어긋나는 문제가 있어(요율이 0일 때는 안 드러나다가 실제 요율이 정해지면 드러날 문제) 뒤늦게
    같은 계산을 추가했다. `docs/creator-stats-query-flow.md` §2-1 참고.
  - **(해결됨) 창작자용 예매내역 CSV 다운로드에도 반영함** — `CreatorReservationDto`/
    `ReservationCsvWriter`(`getReservationsByTicketDate`가 채우는 "멀티켓수수료"/"최종정산금액"
    CSV 컬럼)도 위와 완전히 동일한 구조(플랫폼 수수료만 반영, PG 수수료 없음)였던 문제를 사용자
    요청으로 마저 고쳤다 — `CreatorReservationDto`에 `pgFee` 필드를, `ReservationCsvWriter.HEADER`에
    "멀티켓수수료" 다음 컬럼으로 "PG수수료"를 새로 추가해 CSV 컬럼이 14개→15개로 늘었다. 컬럼을
    고정 인덱스로 파싱하는 기존 CSV 소비자가 있다면 영향을 받는다 — 그런 소비자가 실제로 있는지는
    확인하지 못했다. `docs/creator-stats-query-flow.md` §2-2 참고.
- 정산방법안내,취소수수료 규정문 db저장.
- 배치 재실행(restart) 안전성 — 남은 부분
  - (해결됨) PendingOrderScheduler의 @Scheduled는 이제 매 정각 재활성화되어 있음 — PENDING 주문
    만료 처리가 Redis(Redisson) delayed queue 메인 경로로 바뀌면서, 이 배치는 그걸 놓친 것만
    뒤늦게 잡아내는 안전망 역할로 재정의됨(cutoff도 15분→1시간). 자세한 내용은
    `docs/TICKET_PURCHASE_FLOW_DEV.md` §6 참고.
  - 관리자 배치 재실행 API(AdminController `/admin/batch/job-instances`,
    `POST .../{jobInstanceId}/restart`)가 실제로 JobExplorer/JobOperator 빈을 정상 주입받아
    동작하는지 앱을 기동해서 검증하는 절차가 아직 안 됨(로컬에 DB 붙는 환경에서 확인 필요).
- 계좌 인증(businessAuthCompleted) 게이트를 공연 등록 시점(CreatorService.register, `@RequireBusinessAuth`
  AOP)에 걸어둠 — 계좌 인증 미완료 creator는 공연 등록 자체가 402(PAYMENT_REQUIRED) +
  `BUSINESS_AUTH_REQUIRED` 코드로 차단됨. 다만 이미 등록된(게이트 도입 이전) 공연은 여전히 무방비이고,
  정산 생성(SettlementCreationService)·정산 이체(PlatformTransferClientService) 쪽에는 게이트가 없음 —
  필요하면 해당 지점에도 중복 게이트를 검토.
- (해결됨) 주문 할인액을 `Order.discountAmount` 컬럼에 생성 시점 정확히 기록하도록 함(전에는 저장 안 하고
  `estimateDiscountAmount()`로 매번 역산 — 정확한 원가 재현이 아닌 추정치였음), 관객 주문 조회/창작자
  예매자 리스트·CSV/회차별 정산 요약에 노출 추가, 유료 주문 취소(`cancelPayment`/`adminCancelPayment`)를
  PortOne 취소 성공 직후 같은 트랜잭션에서 `confirmCancel`로 즉시 DB 확정하도록 바꿈(이전엔 웹훅만 DB를
  확정 — confirm()과 비대칭이었음, 웹훅은 이제 멱등 보정 경로로만 남음). `docs/TICKET_PURCHASE_FLOW_DEV.md`
  §3/§3-2 참고.
  - **(미해결, 이번에 발견) 관객용 주문 조회(`GET /order/orders`)의 `finalPaymentAmount`가 FIXED 할인 +
    복수 매수 주문에서 실제 결제금액과 어긋남**: `OrderListDto.applyDiscount()`가 `rawTotal - value`만
    계산하고 수량(count)을 곱하지 않는다 — 반면 실제 주문 생성 로직(`TicketOrderTransactionService.applyDiscount`,
    `originalPrice - value * totalCount`)과 다른 조회 쿼리들(`getOrderAggsForSummary`/
    `getReservationsByTicketDate`, 둘 다 이 문제를 이미 한 번 고친 이력이 있음 — 주석 참고)은 전부
    수량을 곱한다. 즉 FIXED 할인 + 2매 이상 주문의 목록 API 응답이 실제 `order.paidAmount`와 다르게
    보일 수 있다. 이번 작업(할인액 표시 추가)에서는 `OrderListDto`가 `order.discountAmount`/
    `order.paidAmount`를 직접 쓰지 않고 기존 방식(ticketInfoDtosList 재계산)을 그대로 둔 채 필드만
    추가했으므로 이 버그를 건드리지 않았다 — 고치려면 `finalPaymentAmount`도 재계산이 아니라
    `order.getOriginalPaidAmount()`를 직접 쓰도록 바꿔야 하는데, 그러면 기존 테스트
    (`OrderAdvanceRepositoryImplTest.FinalPaymentAmount`, 특히 `fixedDiscount_subtractsFromTotal`)가
    현재의 "잘못된" 값을 정답으로 고정해 두고 있어 함께 갱신이 필요하다.
- (해결됨) fcm_token 이력 정리 배치 없음 — fcm 토큰을 로그인 세션(Redis)에 귀속시키는 재설계로
  `fcm_token` 테이블이 token 하나당 행 하나만 갖는 upsert 장부로 바뀌면서(더 이상 등록마다 새 행이
  쌓이지 않음), 애초에 정리 배치가 필요한 문제 자체가 사라짐. 자세한 내용은
  `docs/FCM_TOKEN_SESSION_DEV.md` 참고.
- outbox/inbox 패턴 도입(`docs/OUTBOX_CDC_FLOW_DEV.md`) 관련 남은 부분:
  - **(임시 전환 중, `fix/cdcToDataPollingTemp` 브랜치, task.md)**: `OutboxCdcEngine`(Debezium
    CDC)을 잠시 꺼두고 `OutboxPollingScheduler`(30초 주기 폴링, Batch Job/Step 없이
    `@Transactional` 메서드 하나로 조회/발행/표시를 겸함)로 대체했다 — CDC 코드/`cdc.*`·`CDC_*`
    환경변수는 삭제하지 않고 주석 처리만 해뒀다. 언젠가 CDC로 되돌려야 함: `OutboxCdcEngine`/
    `cdc.*`(application-dev.yaml)/`CDC_*`(docker-compose.yml) 주석 해제 +
    `OutboxPollingScheduler`와 `OutboxEvent.publishedAt`(마이그레이션 064)를 정리. 되돌리기 전
    까지는 폴링 주기(30초)만큼 이벤트 발행이 지연될 수 있음(CDC는 WAL 커밋 즉시 발행).
  - outbox_event/inbox_event 둘 다 오래된 row를 정리(아카이빙/삭제)하는 배치가 아직 없음 —
    CDC가 WAL만 읽으므로(현재는 폴링이 published_at으로 표시) row가 계속 남아 있어도 기능상
    문제는 없지만 테이블이 무기한 커짐.
  - DB 프로바이더를 이전(현재 Supabase → 추후 다른 클라우드 Postgres)하면 REPLICATION role
    생성 + `CREATE PUBLICATION outbox_cdc_publication`을 새 인스턴스에서 반드시 다시 실행해야
    함 — 코드/마이그레이션으로 자동화돼 있지 않으니 이전 체크리스트에 포함시킬 것.
  - `failed_event` 테이블은 `inbox_event`로 완전히 흡수되며 코드에서는 더 이상 쓰지 않지만, 과거
    기록 보존을 위해 DB에서 DROP하지는 않았다(`docs/OUTBOX_CDC_FLOW_DEV.md`의 "failed_event →
    inbox_event 완전 통합" 참고). 완전히 제거하려면 별도 liquibase changeset으로 명시적
    DROP TABLE을 추가해야 함 — 과거 실패 이력 조회가 더 이상 필요 없다고 판단되면 진행.
  - 관리자 API `/admin/failed-event/*`는 이제 내부적으로 `inbox_event`를 다루지만 URL은 하위
    호환을 위해 그대로 유지했다 — 프론트와 협의해 `/admin/inbox-event/*` 등으로 이름을 바꿀지는
    선택 사항.
  - `member/business` 계좌 인증은 이 세션에서 KG이니시스 계좌인증서비스(acctchk) 2단계 팝업 인증
    흐름(`BusinessAuthService.initiateSubmit`/`initiateUpdate`/`confirmVerification`)으로 완전히
    바뀌었다 — 구버전 PortOne 단일 단계 등록/수정(`submit`/`update`, outbox 타입
    `PLATFORM_PARTNER_REGISTER`/`PLATFORM_PARTNER_UPDATE`)은 더 이상 새로 발행되지 않는다. 그
    소비 로직(`processRegistration`/`processUpdate`/`markFailed`)은 DLQ 재시도 경로 대비용으로만
    남겨뒀다(정산 지급요청 자동 발행을 껐을 때와 동일한 판단).
- (해결됨, task.md 1~2번) **`Member.businessAuthCompleted` 기본값 버그 수정(creator 전용으로 좁힘) +
  KG이니시스 관련 API에 이 값이 어떻게 세팅되는지 문서 보강**
  - **버그**: 위 "KG이니시스 API 임시 비활성화" 조치에서 신규 회원 기본값을 `true`로 바꿀 때
    `memberType`과 무관하게 전체 회원(AUDIENCE/MASTER 포함)에게 적용되고 있었다 — 이 플래그는
    creator 계좌/파트너 인증 완료 여부만 나타내는 값이라 AUDIENCE/MASTER에게는 애초에 의미가
    없고, 인증한 적 없는 일반 회원이 `MemberResponse.businessAuthCompleted`로 "인증완료"처럼
    보이는 문제였다.
  - `Member` 필드 기본값을 다시 `false`로 되돌리고, 생성자에서 `memberType == CREATOR`일 때만
    `true`로 세팅하도록 고쳤다(`Member.java` 필드 javadoc/생성자 참고). `076-...` changeset(기존
    creator 일괄 백필)은 원래도 `WHERE member_type = 'CREATOR'`로 범위가 맞았어서 그대로 뒀고,
    컬럼 `DEFAULT`만 `080-business-auth-completed-creator-only-default.sql`로 다시 `FALSE`로
    되돌렸다(JPA insert는 항상 값을 명시적으로 보내므로 이 DEFAULT는 raw SQL 등 JPA를 거치지 않는
    경로에만 영향 — 실질적 영향은 적지만 컬럼 정의 자체의 정합성을 위해 되돌림). 이 브랜치는 아직
    master에 병합·배포된 적이 없어 실제 DB에 AUDIENCE/MASTER가 잘못된 값으로 쌓인 적은 없다고 보고
    데이터 백필은 생략했다. 회귀 테스트는 `MemberBusinessAuthCompletedTest`에 audience 기본값
    `false` 케이스를 추가.
  - **문서 보강(task.md 2번)**: `IniServiceAvailabilityGuard`/`BusinessAuthController`
    javadoc과 `docs/BUSINESS_AUTH_ACCOUNT_VERIFICATION_DEV.md`가 "신규 회원 기본값"이라고
    뭉뚱그려 쓰던 서술을 "신규 **creator** 회원 기본값"으로 정정하고, 잘못된 changelog 참조
    (`071-...`, 실제로는 무관한 "해외 공연 venue name 추가" changeset)를 실제 파일명
    (`076-business-auth-completed-temp-true.sql`)으로 고쳤다.
- (해결됨, task.md 3번) **취소 예상 금액 조회(`CancelAmountPreviewResponse`)/취소 완료
  (`PaymentCancelResponse`) 응답에 누락됐던 값 보강** — 두 응답 다 `paymentId`/금액 정도만 있어
  취소 확인·완료 화면을 그리기엔 부족했다.
  - **추가한 필드**: 두 응답 모두 `cancelFeeAmount`(취소 수수료 — 별도 정률 수수료가 있는 게
    아니라 "취소 전 잔액 − 실제/예상 환불액"으로 계산, 즉 관람일 기준 환불 비율 정책 자체가 곧
    수수료 산정 기준), `refundMethod`(환불 수단 — `Order.paymentMethod`에 저장된 결제수단
    대분류 라벨, 예: "카드". 카드사명 등 세부 정보는 애초에 저장하지 않아 제공하지 않음),
    `expectedRefundPeriod`(환불 처리 예상 기간 안내 문구 — 신규 `RefundPeriodGuideResolver`가
    `refundMethod`로부터 매핑. 실시간 조회값이 아니라 참고용 고정 안내다). 조회 응답에는
    `cancelableUntil`(취소 가능 마감 시각=공연 시작 시각, `assertCancellable`이 이 시각 이후를
    막는 바로 그 값)을, 완료 응답에는 `refundAmount`(실제 환불액)/`cancelledAt`(취소 처리 시각)을
    추가로 얹었다. 취소 수수료 자체를 위한 별도 필드·정책은 새로 만들지 않았다 — 이미 존재하는
    환불 비율 정책(`RefundPolicy`)에서 파생되는 값이라 판단.
  - **소비자 직접 취소**(`previewCancelAmount`/`cancelPayment`)는 GET 조회 시점에 계산한
    `paymentMethod`/`cancelableUntil`을 `CancelAmountPreview`(Redis 캐시 페이로드, 콜론 구분
    문자열 직렬화)에 함께 담아뒀다가 실제 취소 처리 시점에 재계산 없이 그대로 반영한다 — 기존
    "GET 조회 시점 값을 그대로 소비"하는 철학(task.md 1~3번)과 동일선상. **관리자 대행 환불**
    (`adminCancelPayment`)은 이 캐시를 거치지 않으므로(task.md 4번 범위 제한) 이미 로드해 둔
    `Order` 엔티티에서 직접 `paymentMethod`/`paidAmount`를 읽어 독립적으로 조립한다 — 단
    `confirmCancel()`이 같은 트랜잭션의 동일 영속성 컨텍스트에서 `order.paidAmount`를 그 자리에서
    감액하므로, 취소 전 잔액은 `confirmCancel` 호출 **전**에 미리 변수로 잡아둬야 한다.
  - `RefundPeriodGuideResolver`(순수 매핑 함수, `PaymentMethodLabelResolver`와 같은 패키지)는
    카드사명·신용/체크 구분까지는 저장하지 않는 `Order.paymentMethod`의 한계로, 사용자가 준 안내
    표(신용카드 3~5일/체크카드 2~5일 등)를 결제수단 대분류 단위로 뭉쳐서(예: "카드"는 2~5일)
    안내한다. 편의점 결제/상품권/암호화폐/기타처럼 안내 기준이 없는 결제수단은 `null`(생략).
# QUESTION
- (해결됨) 수수료 같은건 일단 platform fee만 고려하긴했는대 문서상의 수수료는 무슨의미인가...?
  → 확인 결과 이니시스 "지급요청" 매뉴얼(https://manual.inicis.com/iniweb/opmall_aml.html#req)에는
  PG 수수료 관련 필드/설명이 아예 없다 — 수수료 계산은 PG사 API가 대신해주는 게 아니라 우리가 직접
  계산해서 정산금액에 반영해야 하는 값이었다. 그래서 `pg.fee-rate-percent`라는 별도 설정값을 새로
  만들어 플랫폼 수수료와 같은 방식(할인 적용 후 결제금액 기준)으로 계산하도록 했다(위 TODO 항목 참고).
- 결제수단을 현재 카카오페이 같은 간편, 카드 결제만ㅁ 고려했는대 가상계좌결제도 하시는건가?
- (해결됨) `OrderListFilter`(`UPCOMING_SUCCESS`/`PAST_SUCCESS`)가 왜 "공연 시작 전/후"로 나뉘어
  있는지 도입 커밋(`a917cd5`)까지 확인했으나 이유가 기록돼 있지 않았다 → 굳이 유지할 이유가 없다는
  사용자 판단에 따라 `SUCCESS` 하나로 통합했다(공연 시작 전후 구분 제거). `OrderListFilter`,
  `OrderAdvanceRepositoryImpl.orderListFilterCondition`, `OrderController` 참고.
- 주의사항같은거 프론트에서 파일로지니고있는게 좋지앟나?앱이라다른감..?
- 해외 공연(Ticketmaster) 조회 기준을 공연 자체의 시작/종료일(`dates.start`/`dates.end`)이 아니라
  예매 시작/종료일(`sales.public.startDateTime`/`endDateTime`) 기반으로 바꾸는 방향.
  - **(완료) 파싱/저장**: `TicketmasterEventDetail`에 `sales.public.start/endDateTime` 매핑 추가,
    `TicketmasterDetailItemProcessor`가 UTC instant 문자열을 `LocalDateTime`으로 변환해
    `OverseaPerformance.salesStartDate`/`salesEndDate`에 저장(Liquibase
    `084-add-sales-dates-to-oversea-performance.sql`). 아직 어디서도 읽지 않고 기록만 하는
    단계다.
  - **(미해결) 조회 전환**: `OverseaAdvanceRepository.buildFilter()`가 이 값을 쓰도록 바꾸는 건
    보류 — `sales.public.endDateTime`은 보통 공연 시작 시각과 거의 같거나 그 직전이라, `dates.end`
    (대부분 null)보다 "아직 예매 가능한가"를 보여주는 데 더 실질적인 신호가 될 수 있다는 가설.
    실제 수집된 값을 보고 null 비율/분포를 확인한 뒤 진행할 것.
  - 목록 수집 API(`/events.json`) 자체의 `startDateTime`/`endDateTime` 파라미터는 둘 다 이벤트의
    "시작일" 범위만 거를 수 있을 뿐 공연 자체의 종료일 필터는 지원하지 않는다 — 그래서 "끝난 공연
    제외"는 애초에 API 단에서 못 하고 우리 DB 쿼리에서 처리해야 한다.
  - (해결됨) 목록 수집 배치의 `startDateTime`/`endDateTime` 윈도우를 실행시각 ~ 실행시각+1년으로 바꿨다
    (`TicketmasterBatchConfig.java`).





# 해당 브랜치 작업 필요사항
1.fcm전송 로직에서 실패시 dlq전송 로직과 토큰 제거로직에 대한 수정필요. 전자는 dlq전송을 다이렉트로하는대 이거좀 손보고,
후자는 토큰제거로직에서 해당 토큰을 쥐고있는 redis세션 정리도 필요해보임.
2. parttner 등록 ,업데이트 api에서 kg이니시스 사용중인대 같은 회원 등록시도시 에러코드, 업데이트 같은 애에대한 중복업데이트
시도시 어떻게 처리될지 좀봐야할듯. 아래에 kg이니시스 api후에 db업데이트로직이있는대 이게 에러가나서 저장이안되서 
이미 등록된 회원에 대해서 같은 작업을 할수있기때문.-->이건 kg이니시스 문의가 필요해보임 
   - (2026-11-27 확인) 이니시스는 이미 등록된 idMall로 INS를 다시 보내면 에러를 돌려주고(결과코드 02/04), 갱신은
     UPD로만 된다. 그래서 INS가 02/04로 거절되면 같은 값으로 UPD를 한 번 더 시도해, 이니시스 등록 후 DB 반영만 실패했던
     회원도 재시도로 등록 완료까지 가게 했다(PlatformPartnerClientService.registerPartnerIfAbsent). 정말 미등록이면 UPD도
     거절돼 원래 INS 에러를 그대로 던진다.
   - 반대로 UPD가 04(미등록 상태에서 갱신요청)로 거절되면(로컬엔 BusinessAuth가 있지만 이니시스 등록이 안 된 회원의 계좌 수정·
     연락처 재동기화) 같은 값으로 INS를 한 번 보내 등록한다(updatePartner). 회원 탈퇴 표시(markPartnerWithdrawn)는 04면 표시할
     파트너가 없는 것이라 등록하지 않고 정상 처리로 끝낸다.
일단 master병합후에 현재 payment로직이랑 합칠필요가잇어보임.
3. 정산 시스템도 현재 mq기반으로 바꿔놧는대 애도 2번과같은 문제를 생각해볼필요가있음. 단 송금결과를 조회하는 api가있으니까
이거 사전조회를 바탕으로 먼저 체크하는 로직이 선행되어야할거같긴하다.
4. 회원 처리단계 mq레벨에서 delete by performance도메인 로직으로 올리는게 좋을듯.굳이 mq레벨에서 진행할필요는없어보인다.
5. 회원 탈퇴 플로우에서 mq처리레벨에서 unlink 실패시 어떻게 핸들링할지 생각하기.
6. 공연조회시에 detail 데이터에 대한 l1 cache 이용하기. https://share.gemini.google/1Ix2JNdtdaQh  참조 해당 ㄹ이크를보고
redis stack 관련 설정도 손봐야할듯.
7. task.md 6-1 "공연장 속성 추가"는 구체 필드 스펙이 없어 이번 반영(할인명/최대4개, 공연장 필드 아닌
   나머지 항목들)에서 제외했다 — 프론트와 어떤 속성인지 확정 후 별도로 진행할 것.