package com.yeogong.demo.alarm.repository;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.performance.entity.SeasonFixture;
import com.yeogong.demo.alarm.AlarmHistory;
import com.yeogong.demo.alarm.AlarmSourceType;
import com.yeogong.demo.alarm.dto.AlarmHistoryCursorResponse;
import com.yeogong.demo.alarm.dto.AlarmHistoryItemDto;
import com.yeogong.demo.alarm.event.AlarmNotificationEvent;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.outbox.repository.InboxEventRepository;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 알림 기록의 저장·조회 쿼리를 실제 Postgres로 검증한다 — 읽음 표시 조건부 UPDATE, 최신순 커서 페이징, 공지 알림 outbox의
 * INSERT ... SELECT 수신자 추리기, 알림 inbox 처리권과 알림 기록을 한 문장으로 만드는 upsert.
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, AlarmHistoryAdvanceRepository.class, AlarmOutboxJdbcRepository.class,
        PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@DisplayName("알림 기록 저장소 — 실제 Postgres")
class AlarmHistoryRepositoryTest {

    @Autowired private TestEntityManager em;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private AlarmHistoryRepository alarmHistoryRepository;
    @Autowired private AlarmHistoryAdvanceRepository alarmHistoryAdvanceRepository;
    @Autowired private AlarmOutboxJdbcRepository alarmOutboxJdbcRepository;

    private InboxEventRepository inboxEventRepository;
    // 다른 테스트가 남긴 옛 모양 payload가 섞여 있어도 걸러 읽도록 모르는 필드는 무시한다.
    private final ObjectMapper objectMapper = new ObjectMapper()
            .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    @BeforeEach
    void setUp() {
        inboxEventRepository = new InboxEventRepository(jdbcTemplate);
    }

    // 알림 기록은 JPA로 저장하지 않는다(id = inbox id) — 소비측과 같이 SQL로 넣는다.
    private void insertAlarm(long id, long memberId, boolean read) {
        jdbcTemplate.update("""
                INSERT INTO alarm_history (id, member_id, subject, body, source_type, source_id, is_read, create_date, update_date)
                VALUES (?, ?, ?, ?, 'ORDER', ?, ?, now(), now())
                """, id, memberId, "제목" + id, "본문" + id, id + 1000, read);
    }

    private long nextBaseId() {
        // 다른 테스트 데이터와 겹치지 않는 id 대역
        return Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000L) * 100 + 1_000_000_000L;
    }

    @Nested
    @DisplayName("markRead — 본인 알림만 읽음 표시")
    class MarkRead {

        @Test
        @DisplayName("본인 알림이면 1행이 바뀌고, 이미 읽은 알림에 다시 불러도 1행이다")
        void own_updatedIdempotently() {
            long id = nextBaseId();
            insertAlarm(id, 7L, false);

            assertThat(alarmHistoryRepository.markRead(id, 7L)).isEqualTo(1);
            assertThat(alarmHistoryRepository.markRead(id, 7L)).isEqualTo(1);

            AlarmHistory saved = alarmHistoryRepository.findById(id).orElseThrow();
            assertThat(saved.isRead()).isTrue();
            assertThat(saved.isOwnedBy(7L)).isTrue();
        }

        @Test
        @DisplayName("남의 알림이면 0행이고 읽음 표시가 바뀌지 않는다")
        void otherMember_zero() {
            long id = nextBaseId();
            insertAlarm(id, 7L, false);

            assertThat(alarmHistoryRepository.markRead(id, 8L)).isZero();
            assertThat(alarmHistoryRepository.findById(id).orElseThrow().isRead()).isFalse();
        }
    }

    @Nested
    @DisplayName("getList — 회원별 최신순 커서 페이징(20건)")
    class GetList {

        @Test
        @DisplayName("본인 알림만 id 역순 20건, 커서로 다음 페이지를 이어 읽고 마지막엔 hasNext=false")
        void cursorPaging() {
            long base = nextBaseId();
            long memberId = base; // 회원도 테스트마다 다르게
            List<Long> ids = new ArrayList<>();
            for (int i = 0; i < 22; i++) {
                insertAlarm(base + i, memberId, i % 2 == 0);
                ids.add(base + i);
            }
            insertAlarm(base + 50, memberId + 1, false); // 다른 회원

            AlarmHistoryCursorResponse first = alarmHistoryAdvanceRepository.getList(memberId, null);
            assertThat(first.hasNext()).isTrue();
            assertThat(first.items()).extracting(AlarmHistoryItemDto::alarmId)
                    .containsExactlyElementsOf(ids.reversed().subList(0, 20));

            AlarmHistoryItemDto top = first.items().get(0);
            assertThat(top.subject()).isEqualTo("제목" + (base + 21));
            assertThat(top.body()).isEqualTo("본문" + (base + 21));
            assertThat(top.sourceType()).isEqualTo(AlarmSourceType.ORDER);
            assertThat(top.sourceId()).isEqualTo(base + 21 + 1000);
            assertThat(top.read()).isFalse();
            assertThat(top.createdAt()).isNotNull();

            Long cursor = first.items().get(19).alarmId();
            AlarmHistoryCursorResponse second = alarmHistoryAdvanceRepository.getList(memberId, cursor);
            assertThat(second.hasNext()).isFalse();
            assertThat(second.items()).extracting(AlarmHistoryItemDto::alarmId)
                    .containsExactly(ids.get(1), ids.get(0));
        }
    }

    @Nested
    @DisplayName("tryBeginAlarmProcessing — 처리권과 알림 기록을 한 문장으로")
    class TryBeginAlarmProcessing {

        private AlarmNotificationEvent alarm(long memberId) {
            return new AlarmNotificationEvent(memberId, "위키드 구매 완료", "55,000원이 결제되었습니다", AlarmSourceType.ORDER, 345L);
        }

        @Test
        @DisplayName("처음 잡으면 inbox id와 같은 id로 읽지 않은 알림 기록이 생긴다")
        void firstTime_createsAlarmWithInboxId() {
            UUID eventId = UUID.randomUUID();

            boolean acquired = inboxEventRepository.tryBeginAlarmProcessing(eventId, OutboxEventType.TICKET_NOTIFICATION,
                    "{}", LocalDateTime.now(), alarm(77L));

            assertThat(acquired).isTrue();
            Long inboxId = inboxEventRepository.findIdByEventId(eventId).orElseThrow();
            AlarmHistory saved = alarmHistoryRepository.findById(inboxId).orElseThrow();
            assertThat(saved.getMemberId()).isEqualTo(77L);
            assertThat(saved.getSubject()).isEqualTo("위키드 구매 완료");
            assertThat(saved.getBody()).isEqualTo("55,000원이 결제되었습니다");
            assertThat(saved.getSourceType()).isEqualTo(AlarmSourceType.ORDER);
            assertThat(saved.getSourceId()).isEqualTo(345L);
            assertThat(saved.isRead()).isFalse();
        }

        @Test
        @DisplayName("처리 중(처리권 유효)인 이벤트가 재전달되면 처리권을 못 잡고 알림 기록도 더 생기지 않는다")
        void activeLease_skipsWithoutNewAlarm() {
            UUID eventId = UUID.randomUUID();
            inboxEventRepository.tryBeginAlarmProcessing(eventId, OutboxEventType.TICKET_NOTIFICATION,
                    "{}", LocalDateTime.now(), alarm(78L));

            boolean again = inboxEventRepository.tryBeginAlarmProcessing(eventId, OutboxEventType.TICKET_NOTIFICATION,
                    "{}", LocalDateTime.now(), alarm(78L));

            assertThat(again).isFalse();
            assertThat(countAlarms(78L)).isEqualTo(1);
        }

        @Test
        @DisplayName("FAILED 뒤 재시도로 다시 잡으면 진행하지만, 같은 id의 알림 기록이 이미 있어 하나만 남고 읽음 표시도 유지된다")
        void retryAfterFailure_keepsSingleAlarm() {
            UUID eventId = UUID.randomUUID();
            inboxEventRepository.tryBeginAlarmProcessing(eventId, OutboxEventType.TICKET_NOTIFICATION,
                    "{}", LocalDateTime.now(), alarm(79L));
            Long inboxId = inboxEventRepository.findIdByEventId(eventId).orElseThrow();
            alarmHistoryRepository.markRead(inboxId, 79L);
            inboxEventRepository.markFailed(eventId, "FCM 일시 오류");

            boolean retried = inboxEventRepository.tryBeginAlarmProcessing(eventId, OutboxEventType.TICKET_NOTIFICATION,
                    "{}", LocalDateTime.now(), alarm(79L));

            assertThat(retried).isTrue();
            assertThat(inboxEventRepository.findIdByEventId(eventId)).contains(inboxId);
            assertThat(countAlarms(79L)).isEqualTo(1);
            assertThat(alarmHistoryRepository.findById(inboxId).orElseThrow().isRead()).isTrue();
        }

        @Test
        @DisplayName("DONE으로 끝난 이벤트가 재전달되면 처리권을 못 잡는다")
        void done_skips() {
            UUID eventId = UUID.randomUUID();
            inboxEventRepository.tryBeginAlarmProcessing(eventId, OutboxEventType.TICKET_NOTIFICATION,
                    "{}", LocalDateTime.now(), alarm(80L));
            inboxEventRepository.markDone(eventId);

            assertThat(inboxEventRepository.tryBeginAlarmProcessing(eventId, OutboxEventType.TICKET_NOTIFICATION,
                    "{}", LocalDateTime.now(), alarm(80L))).isFalse();
            assertThat(countAlarms(80L)).isEqualTo(1);
        }

        private int countAlarms(long memberId) {
            em.clear();
            return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM alarm_history WHERE member_id = ?",
                    Integer.class, memberId);
        }
    }

    @Nested
    @DisplayName("insertPerformanceNoticeAlarmOutbox — 수신자 한 명당 outbox 한 행")
    class NoticeAlarmOutbox {

        private Performance performance;
        private TicketDate date1;
        private TicketDate date2;

        @BeforeEach
        void setUpPerformance() {
            Member creator = persistMember(MemberType.CREATOR, true);
            performance = persistPerformance(creator);
            date1 = persistTicketDate(performance);
            date2 = persistTicketDate(performance);
        }

        @Test
        @DisplayName("공연 전체 대상 — 결제완료 주문이 있고 알림을 켠 회원마다 한 행(주문이 여러 건이어도 한 번), payload는 소비측 이벤트 모양")
        void wholePerformance_onePerRecipient() throws Exception {
            Member a = persistMember(MemberType.AUDIENCE, true);
            Member b = persistMember(MemberType.AUDIENCE, true);
            Member off = persistMember(MemberType.AUDIENCE, false);
            Member pendingOnly = persistMember(MemberType.AUDIENCE, true);
            persistOrder(a, date1, TicketOrderStatus.SUCCESS);
            persistOrder(a, date2, TicketOrderStatus.SUCCESS);
            persistOrder(b, date2, TicketOrderStatus.SUCCESS);
            persistOrder(off, date1, TicketOrderStatus.SUCCESS);
            persistOrder(pendingOnly, date1, TicketOrderStatus.PENDING);
            em.flush();
            long noticeId = nextBaseId();

            int inserted = alarmOutboxJdbcRepository.insertPerformanceNoticeAlarmOutbox(
                    noticeId, performance.getId(), null, "[테스트 공연] 새 공지", "공지 제목");

            assertThat(inserted).isEqualTo(2);
            List<AlarmNotificationEvent> events = outboxEvents(noticeId);
            assertThat(events).extracting(AlarmNotificationEvent::recipientMemberId)
                    .containsExactlyInAnyOrder(a.getId(), b.getId());
            assertThat(events).allSatisfy(e -> {
                assertThat(e.subject()).isEqualTo("[테스트 공연] 새 공지");
                assertThat(e.body()).isEqualTo("공지 제목");
                assertThat(e.sourceType()).isEqualTo(AlarmSourceType.PERFORMANCE_NOTICE);
                assertThat(e.isComplete()).isTrue();
            });
            assertThat(outboxEventIds(noticeId)).hasSize(2).doesNotHaveDuplicates();
        }

        @Test
        @DisplayName("회차 대상 — 그 회차의 결제완료 주문 회원만")
        void ticketDate_onlyThatSession() throws Exception {
            Member a = persistMember(MemberType.AUDIENCE, true);
            Member b = persistMember(MemberType.AUDIENCE, true);
            persistOrder(a, date1, TicketOrderStatus.SUCCESS);
            persistOrder(b, date2, TicketOrderStatus.SUCCESS);
            em.flush();
            long noticeId = nextBaseId();

            int inserted = alarmOutboxJdbcRepository.insertPerformanceNoticeAlarmOutbox(
                    noticeId, performance.getId(), date1.getId(), "[테스트 공연] 새 공지", "회차 공지");

            assertThat(inserted).isEqualTo(1);
            assertThat(outboxEvents(noticeId)).extracting(AlarmNotificationEvent::recipientMemberId)
                    .containsExactly(a.getId());
        }

        @Test
        @DisplayName("대상이 없으면 0행")
        void noRecipients_zero() {
            assertThat(alarmOutboxJdbcRepository.insertPerformanceNoticeAlarmOutbox(
                    nextBaseId(), performance.getId(), null, "s", "b")).isZero();
        }

        private List<AlarmNotificationEvent> outboxEvents(long noticeId) throws Exception {
            List<String> payloads = jdbcTemplate.queryForList(
                    "SELECT payload FROM outbox_event WHERE event_type = ?", String.class,
                    OutboxEventType.PERFORMANCE_NOTICE_NOTIFICATION.name());
            List<AlarmNotificationEvent> result = new ArrayList<>();
            for (String payload : payloads) {
                AlarmNotificationEvent event = objectMapper.readValue(payload, AlarmNotificationEvent.class);
                if (Long.valueOf(noticeId).equals(event.sourceId())) {
                    result.add(event);
                }
            }
            return result;
        }

        private List<String> outboxEventIds(long noticeId) throws Exception {
            List<java.util.Map<String, Object>> rows = jdbcTemplate.queryForList(
                    "SELECT event_id::text AS event_id, payload FROM outbox_event WHERE event_type = ?",
                    OutboxEventType.PERFORMANCE_NOTICE_NOTIFICATION.name());
            List<String> result = new ArrayList<>();
            for (java.util.Map<String, Object> row : rows) {
                AlarmNotificationEvent event = objectMapper.readValue(row.get("payload").toString(), AlarmNotificationEvent.class);
                if (Long.valueOf(noticeId).equals(event.sourceId())) {
                    result.add(row.get("event_id").toString());
                }
            }
            return result;
        }

        private Member persistMember(MemberType type, boolean orderNotification) {
            Member member = em.persist(Member.builder()
                    .email("m-" + UUID.randomUUID() + "@test.com")
                    .nickName("테스터")
                    .loginType(LoginType.LOCAL)
                    .memberType(type)
                    .memberStatus(MemberStatus.COMPLETE)
                    .emailWhiteList(EmailWhiteList.NONE)
                    .build());
            em.flush();
            jdbcTemplate.update("UPDATE member SET order_notification_enabled = ? WHERE id = ?",
                    orderNotification, member.getId());
            return member;
        }

        private Performance persistPerformance(Member owner) {
            Performance perf = Performance.builder()
                    .kopisId("KOPIS-" + UUID.randomUUID())
                    .title("테스트 공연")
                    .venue_name("테스트 공연장")
                    .posterUrl("https://example.com/poster.jpg")
                    .area("서울특별시")
                    .member(owner)
                    .build();
            return em.persist(perf);
        }

        private TicketDate persistTicketDate(Performance perf) {
            return em.persist(TicketDate.builder()
                    .season(SeasonFixture.persistFirst(em.getEntityManager(), perf))
                    .enableDate(LocalDateTime.now().plusDays(7))
                    .amountLeft(50L)
                    .build());
        }

        private void persistOrder(Member member, TicketDate ticketDate, TicketOrderStatus status) {
            em.persist(Order.builder()
                    .member(member)
                    .paymentKey("pk-" + UUID.randomUUID())
                    .ticketDate(ticketDate)
                    .performance(performance)
                    .ticketOrderStatus(status)
                    .build());
        }
    }
}
