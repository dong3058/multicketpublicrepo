package com.yeogong.demo.outbox;

// 기존 event/EventController에 모여 있던 5개 @TransactionalEventListener(AFTER_COMMIT) 메서드와
// 1:1로 대응한다. 새 이벤트를 outbox로 추가할 때는 여기에 타입을 추가하고 RabbitMqManager의
// processOutboxEvent() 스위치문에도 분기를 추가해야 한다.
public enum OutboxEventType {
    MEMBER_UPDATE,
    MEMBER_DELETE,
    MEMBER_REJECTED_MAIL,
    MAINTENANCE_REDIS_EVICT,
    // BusinessAuthService.confirmVerification() — 계좌 인증 저장/갱신(같은 트랜잭션)과 이니시스 AML 파트너
    // 등록/수정(외부 API 호출)을 분리한다(처음엔 구 submit()/update()가 PortOne 파트너용으로 도입).
    // PlatformPartnerRegistrationEvent 참고.
    PLATFORM_PARTNER_REGISTER,
    PLATFORM_PARTNER_UPDATE,
    // IdentityVerificationService#verifyIdentity — 본인인증 재인증으로 실명은 그대로인데 전화번호만 바뀐 경우,
    // 이미 등록된 정산 파트너의 연락처(noTel)만 재동기화한다(계좌 인증 재검증까지는 필요 없음).
    // 예전엔 EventController가 @Async + @TransactionalEventListener(AFTER_COMMIT)로 별도 소비했는데,
    // outbox/CDC로 흡수하며 다른 프로듀서들과 같은 방식으로 옮겼다. BusinessAuthPartnerContactSyncEvent 참고.
    PLATFORM_PARTNER_CONTACT_SYNC,
    // InquiryService.createWithWriter() — Inquiry 저장(같은 트랜잭션)과 관리자 Slack 알림(외부 API
    // 호출)을 분리하면서 추가. InquiryCreatedSlackEvent 참고.
    INQUIRY_CREATED_SLACK,
    // TicketPaymentTransactionService의 ...AndNotify() 4종 — 웹훅으로 확정된 주문 DB 상태 변경
    // (같은 트랜잭션)과 FCM 알림 발행(예전엔 fcmService.publishTicketNotification()으로 트랜잭션
    // 밖에서 동기 호출하던 RabbitMQ 발행)을 분리하면서 추가. 이벤트 하나가 수신자 한 명이고 payload는
    // AlarmNotificationEvent(제목·본문·출처)다.
    TICKET_NOTIFICATION,
    // 아래 2개는 원래 대응하는 DB 트랜잭션이 없던(또는 REQUIRES_NEW로 우회하던) 순수 프로듀서를
    // "그 자리에서" outbox로 옮긴 것 — MEMBER_UPDATE 등과 달리 도메인 변경 자체와 페어링되는
    // 트랜잭션은 없지만, outbox insert 자체가 각 프로듀서 메서드 안에서 원자적으로 커밋되고
    // event_id(UUID)를 공짜로 얻는다는 이득은 동일하다.
    // UserLogAop.logUserAction() — AOP advice라 트랜잭션 경계가 없었다. UserLog 엔티티를 그대로
    // payload로 재사용(이미 logQueue 소비 시 Jackson으로 왕복하던 것과 동일한 직렬화 형태).
    USER_LOG,
    // UserLogFlushService.flush() — 조회 로그를 요청마다 outbox에 1건씩 적재하지 않고 Redis 버퍼(UserLogBuffer)에
    // 모았다가 30초마다 묶음으로 적재한다. payload는 UserLog 목록이고, 소비 측은 USER_LOG와 같은 bulk insert를 쓴다.
    // USER_LOG는 배포 전에 쌓인 outbox 행을 처리하려고 남겨 둔다.
    USER_LOG_BATCH,
    // R2WebhookController.handleObjectEvent() — 웹훅 컨트롤러라 DB 쓰기 자체가 없었다.
    R2_OBJECT_UPLOAD,
    // PerformanceUpdateService.update()/deletePerformance() — 공개 상세 조회 L1(Caffeine) 캐시를
    // 무효화한다. 원래는 도메인 트랜잭션 안에서 PerformanceDetailCacheService.invalidate()를 직접
    // 동기 호출했는데, 다른 프로듀서들과 같은 이유(커밋 후 그 자리에서 바로 실행돼야 하는 부수효과를
    // outbox로 옮기면 gap이 사라짐)로 이 타입을 추가했다. PerformanceDetailCacheEvictEvent 참고.
    PERFORMANCE_DETAIL_CACHE_EVICT,
    // ConsentDocumentService.register() — 공개 "현재 약관 문서 목록"(GET /consent-document) Redis
    // 캐시를 무효화한다. task.md 추가 지시(2차) 4번. ConsentDocumentCacheEvictEvent 참고.
    CONSENT_DOCUMENT_CACHE_EVICT,
    // 아래 2개는 도메인 트랜잭션 안에서 Redis를 직접 쓰던 자리를 outbox로 옮긴 것 — 커밋 전에 Redis를
    // 바꾸면 커밋 실패 시 Redis만 반영되거나, 무효화 직후 다른 요청이 커밋 전 DB 값을 다시 캐싱할 수 있었다.
    // NoticeService 등록/수정/삭제 — 긴급 공지 목록 캐시 무효화. UrgentNoticeCacheEvictEvent 참고.
    URGENT_NOTICE_CACHE_EVICT,
    // PerformanceRegisterService.register() / PerformanceUpdateService.update()·deletePerformance() — 자동완성
    // 문서를 커밋된 공연 상태로 upsert/remove. PerformanceAutoCompleteSyncEvent 참고.
    PERFORMANCE_AUTOCOMPLETE_SYNC,
    // MemberService.create() — 화이트리스트에 없는 이메일 도메인으로 가입한 창작자를 PENDING +
    // 관리자 승인(Inquiry) 절차 없이 즉시 COMPLETE 처리하면서, 참고용으로만 관리자 Slack 채널에
    // 알린다. CreatorWhitelistBypassSlackEvent 참고.
    CREATOR_WHITELIST_BYPASS_SLACK,
    // PerformanceNoticeService.create() — 공연 공지 저장(같은 트랜잭션)과 대상 예매자 FCM 알림을 분리한다.
    // 수신자 한 명당 한 행씩 INSERT ... SELECT로 적재한다(AlarmOutboxJdbcRepository). payload는 AlarmNotificationEvent.
    PERFORMANCE_NOTICE_NOTIFICATION,
    // SettlementTransferService.requestTransfer() — 정산 PENDING → PROCESSING 전이(같은 트랜잭션)와 이니시스
    // 지급요청(외부 API 호출)을 분리한다. 소비측이 지급요청 후 접수면 REQUESTED, 그 밖에는 재시도 없이 DLQ를 거쳐 FAILED로 바꾼다.
    // 예전에 같은 이름으로 있다가 지급요청을 관리자 동기 호출로 바꾸며 지웠던 타입을 다시 쓴다. SettlementTransferEvent 참고.
    SETTLEMENT_TRANSFER,
    // PaymentTransactionService — 사용자 confirm()의 결제 성공, 사용자·관리자 취소(confirmCancel) 확정과 같은
    // 트랜잭션에서 예매 안내 메일을 적재한다. 재실행하면 메일이 중복 발송되므로 재실행 허용 타입이 아니다. TicketMailEvent 참고.
    TICKET_MAIL,
    // FestivalGroupingService.regroup() / FestivalGroupService 숨기기·합치기 — 연극제·축제 탭 목록 L1 캐시를 커밋 뒤에 비운다.
    // 캐시만 비우는 동작이라 재실행해도 결과가 같다. FestivalCardCacheEvictEvent 참고.
    FESTIVAL_CARD_CACHE_EVICT,
    // PaymentWebhookService — FAIL/CANCEL 확정 뒤 뒤늦은 Transaction.Paid가 왔는데 PortOne은 결제 완료를 보고하는
    // 웹훅 순서 역전 의심 건을 관리자 Slack 채널에 알린다. 웹훅 처리 경로에는 함께 커밋할 DB 변경이 없지만,
    // Slack 웹훅은 동기 HTTP 호출이라 다른 Slack 알림과 같이 outbox로 보낸다. PaymentWebhookReorderSlackEvent 참고.
    PAYMENT_WEBHOOK_REORDER_SLACK
}
