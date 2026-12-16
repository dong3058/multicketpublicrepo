package com.yeogong.demo.alarm.repository;

import com.yeogong.demo.alarm.AlarmHistory;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AlarmHistoryRepository extends JpaRepository<AlarmHistory, Long> {

    // 본인 알림만 바꾼다 — 남의 알림 id면 0행. 이미 읽은 알림도 1행이라 여러 기기가 동시에 불러도 결과가 같다.
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE AlarmHistory a SET a.read = true WHERE a.id = :id AND a.memberId = :memberId")
    int markRead(@Param("id") Long id, @Param("memberId") Long memberId);
}
