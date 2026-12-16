package com.yeogong.demo.outbox.repository;

import com.yeogong.demo.outbox.InboxEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * 관리자 조회/조작(findById → ignore()/재실행)용 JPA 리포지토리. 핫패스(RabbitMqManager의
 * tryBeginProcessing/markDone/markFailed)는 원자적 upsert가 필요해 {@link InboxEventRepository}
 * (순수 JdbcTemplate)를 그대로 쓰고, 이 리포지토리는 관리자 API 전용이다.
 */
public interface InboxEventJpaRepository extends JpaRepository<InboxEvent, Long> {

    // 관리자 확인 처리 — FAILED이거나 처리권이 만료된 RECEIVED만 IGNORED로 바꾼다. 처리권 만료 비교를 DB 시각으로 하려고
    // native query로 둔다(lease_until도 DB now()로 기록된다). 처리 중인 이벤트면 0을 돌려준다.
    @Modifying(clearAutomatically = true)
    @Query(value = """
            UPDATE inbox_event
            SET status = 'IGNORED', lease_until = NULL, update_date = now()
            WHERE id = :id
              AND (status = 'FAILED' OR (status = 'RECEIVED' AND (lease_until IS NULL OR lease_until < now())))
            """, nativeQuery = true)
    int ignoreIfStopped(@Param("id") Long id);
}
