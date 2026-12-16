package com.yeogong.demo.alarm.repository;

import com.querydsl.core.BooleanBuilder;
import com.querydsl.core.types.Projections;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.yeogong.demo.alarm.dto.AlarmHistoryCursorResponse;
import com.yeogong.demo.alarm.dto.AlarmHistoryItemDto;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static com.yeogong.demo.alarm.QAlarmHistory.alarmHistory;

/**
 * 알림 이력 조회. alarm_history (member_id, id) 인덱스로 회원 등치 + id 역순 범위 스캔 — 정렬 없이 최신순 커서 페이징한다.
 * id는 알림 inbox 행의 id라 소비측이 처음 받은 순서로 커진다.
 */
@Repository
@RequiredArgsConstructor
public class AlarmHistoryAdvanceRepository {

    private static final int PAGE_SIZE = 20;

    private final JPAQueryFactory queryFactory;

    /** 회원의 알림 이력 — 최신순 cursor 페이징. cursorId는 직전 페이지 마지막 이력 id. */
    @Transactional(readOnly = true)
    public AlarmHistoryCursorResponse getList(Long memberId, Long cursorId) {
        BooleanBuilder where = new BooleanBuilder()
                .and(alarmHistory.memberId.eq(memberId));
        if (cursorId != null) {
            where.and(alarmHistory.id.lt(cursorId));
        }

        List<AlarmHistoryItemDto> rows = queryFactory
                .select(Projections.constructor(AlarmHistoryItemDto.class,
                        alarmHistory.id,
                        alarmHistory.subject,
                        alarmHistory.body,
                        alarmHistory.sourceType,
                        alarmHistory.sourceId,
                        alarmHistory.read,
                        alarmHistory.createDate))
                .from(alarmHistory)
                .where(where)
                .orderBy(alarmHistory.id.desc())
                .limit(PAGE_SIZE + 1)
                .fetch();

        boolean hasNext = rows.size() > PAGE_SIZE;
        return new AlarmHistoryCursorResponse(hasNext ? rows.subList(0, PAGE_SIZE) : rows, hasNext);
    }
}
