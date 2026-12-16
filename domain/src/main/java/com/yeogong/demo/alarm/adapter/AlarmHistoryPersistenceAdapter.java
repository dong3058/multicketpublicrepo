package com.yeogong.demo.alarm.adapter;

import com.yeogong.demo.alarm.AlarmHistory;
import com.yeogong.demo.alarm.dto.AlarmHistoryCursorResponse;
import com.yeogong.demo.alarm.port.AlarmHistoryPort;
import com.yeogong.demo.alarm.repository.AlarmHistoryAdvanceRepository;
import com.yeogong.demo.alarm.repository.AlarmHistoryRepository;
import com.yeogong.demo.alarm.repository.AlarmOutboxJdbcRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** {@link AlarmHistoryPort}의 구현 — {@link AlarmHistoryRepository}, {@link AlarmHistoryAdvanceRepository}, {@link AlarmOutboxJdbcRepository}를 감싼다. */
@Component
@RequiredArgsConstructor
public class AlarmHistoryPersistenceAdapter implements AlarmHistoryPort {

    private final AlarmHistoryRepository alarmHistoryRepository;
    private final AlarmHistoryAdvanceRepository alarmHistoryAdvanceRepository;
    private final AlarmOutboxJdbcRepository alarmOutboxJdbcRepository;

    @Override
    public Optional<AlarmHistory> findById(Long id) {
        return alarmHistoryRepository.findById(id);
    }

    @Override
    public int markRead(Long id, Long memberId) {
        return alarmHistoryRepository.markRead(id, memberId);
    }

    @Override
    public int publishPerformanceNoticeAlarms(Long noticeId, Long performanceId, Long ticketDateId,
                                              String subject, String body) {
        return alarmOutboxJdbcRepository.insertPerformanceNoticeAlarmOutbox(
                noticeId, performanceId, ticketDateId, subject, body);
    }

    @Override
    public AlarmHistoryCursorResponse getList(Long memberId, Long cursorId) {
        return alarmHistoryAdvanceRepository.getList(memberId, cursorId);
    }
}
