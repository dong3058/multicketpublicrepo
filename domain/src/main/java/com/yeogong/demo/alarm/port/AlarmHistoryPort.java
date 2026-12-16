package com.yeogong.demo.alarm.port;

import com.yeogong.demo.alarm.AlarmHistory;
import com.yeogong.demo.alarm.dto.AlarmHistoryCursorResponse;

import java.util.Optional;

/** alarm 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL/JDBC 접근은 {@link com.yeogong.demo.alarm.adapter.AlarmHistoryPersistenceAdapter}가 맡는다. */
public interface AlarmHistoryPort {

    Optional<AlarmHistory> findById(Long id);

    /** 본인 알림이면 읽음으로 표시하고 1, 없거나 남의 알림이면 0. 이미 읽은 알림도 1. */
    int markRead(Long id, Long memberId);

    /**
     * 공연 공지 알림 outbox를 수신자(대상 공연 또는 회차의 결제완료 주문이 있고 주문 알림을 켠 회원) 한 명당 한 행씩 한 문장으로 적재한다.
     *
     * @param ticketDateId 특정 회차 대상 공지면 회차 id, 공연 전체 대상이면 null
     * @return 적재한 outbox 수
     */
    int publishPerformanceNoticeAlarms(Long noticeId, Long performanceId, Long ticketDateId, String subject, String body);

    AlarmHistoryCursorResponse getList(Long memberId, Long cursorId);
}
