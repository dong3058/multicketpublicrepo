package com.yeogong.demo.alarm.repository;

import com.yeogong.demo.alarm.AlarmSourceType;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDateTime;

/**
 * 공연 공지 알림 outbox를 수신자 한 명당 한 행씩 적재한다. 수신자가 수백~수천 명일 수 있어 회원 id를 앱으로 읽어 오지 않고
 * INSERT ... SELECT 한 문장으로 쓴다. 호출부(공지 등록) 트랜잭션에 합류해 공지 저장과 함께 커밋된다.
 *
 * <p>payload는 {@code AlarmNotificationEvent}의 JSON 모양 그대로 SQL에서 만든다 — 필드 이름을 바꾸면 여기도 같이 바꿔야
 * 소비측 역직렬화가 맞는다. event_id는 행마다 달라야 해서 DB의 gen_random_uuid()로 만든다. create_date·update_date는 JPA
 * 감사(BaseTime)를 거치지 않으므로 앱 시각으로 직접 넣는다.</p>
 *
 * <p>선택 목록의 바인드 파라미터는 CAST로 타입을 못박는다 — Postgres가 타입 미지정 파라미터를 text로 확정해 버려, 그대로 두면
 * timestamp·bigint 자리에서 타입 불일치 오류가 난다.</p>
 */
@Repository
@RequiredArgsConstructor
public class AlarmOutboxJdbcRepository {

    private static final String INSERT_NOTICE_ALARM_OUTBOX = """
            INSERT INTO outbox_event (event_id, event_type, payload, occurred_at, create_date, update_date)
            SELECT gen_random_uuid(), CAST(? AS VARCHAR),
                   json_build_object('recipientMemberId', r.member_id,
                                     'subject', CAST(? AS TEXT),
                                     'body', CAST(? AS TEXT),
                                     'sourceType', CAST(? AS TEXT),
                                     'sourceId', CAST(? AS BIGINT))::text,
                   CAST(? AS TIMESTAMP), CAST(? AS TIMESTAMP), CAST(? AS TIMESTAMP)
              FROM (SELECT DISTINCT o.member_id
                      FROM orders o
                      JOIN member m ON m.id = o.member_id
                     WHERE %s
                       AND o.ticket_order_status = ?
                       AND m.order_notification_enabled = TRUE) r
            """;

    private final JdbcTemplate jdbcTemplate;

    /**
     * 대상(특정 회차, 없으면 공연 전체)의 결제완료 주문이 있고 주문 알림을 켠 회원마다 공지 알림 outbox 한 행.
     * 회원 조인은 탈퇴로 지워진 member 행을 자연히 걸러낸다.
     *
     * @return 적재한 outbox 수(= 수신 회원 수)
     */
    public int insertPerformanceNoticeAlarmOutbox(Long noticeId, Long performanceId, Long ticketDateId,
                                                  String subject, String body) {
        Timestamp now = Timestamp.valueOf(LocalDateTime.now());
        String sql = INSERT_NOTICE_ALARM_OUTBOX.formatted(
                ticketDateId != null ? "o.ticket_date_id = ?" : "o.performance_id = ?");
        Long target = ticketDateId != null ? ticketDateId : performanceId;
        return jdbcTemplate.update(sql,
                OutboxEventType.PERFORMANCE_NOTICE_NOTIFICATION.name(),
                subject, body, AlarmSourceType.PERFORMANCE_NOTICE.name(), noticeId,
                now, now, now,
                target, TicketOrderStatus.SUCCESS.name());
    }
}
