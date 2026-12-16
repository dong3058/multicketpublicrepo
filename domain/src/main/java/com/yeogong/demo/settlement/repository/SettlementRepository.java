package com.yeogong.demo.settlement.repository;

import com.yeogong.demo.settlement.Settlement;
import com.yeogong.demo.settlement.SettlementStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

public interface SettlementRepository extends JpaRepository<Settlement, Long> {

    // SettlementTransferService.transfer 전용. 지급요청에 쓰는 창작자 값은 id(idMall)뿐이라 creator를
    // fetch join하지 않는다 — detached LAZY 프록시라도 id는 초기화 없이 읽힌다. 예전처럼 JOIN FETCH(내부
    // 조인)로 가져오면 탈퇴로 member row가 하드 삭제된 창작자의 정산은 조회 자체가 안 된다.
    @Query("SELECT s FROM Settlement s WHERE s.id = :id")
    Optional<Settlement> findByIdForTransfer(@Param("id") Long id);

    // ── 지급요청 상태 전이 — 전부 "기대 상태일 때만 바꾸는" 조건부 UPDATE다. 반환값(바뀐 row 수)이 0이면 다른 요청·
    // 메시지가 먼저 상태를 바꾼 것이다. 조회 후 엔티티를 고쳐 커밋하는 방식과 달리 확인과 변경이 한 문장이라, 여러
    // 서버·여러 컨슈머가 동시에 들어와도 한 쪽만 성공한다. 엔티티 수정 경로와 섞여도 충돌을 감지하도록 version도 올린다.

    /**
     * PENDING(첫 요청)·FAILED(관리자 재시도) → PROCESSING. 조회 시점의 상태·차수가 그대로일 때만 바꿔, 그 시점에 만든
     * X-Request-ID와 outbox 이벤트가 어긋나지 않게 한다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Settlement s SET s.status = com.yeogong.demo.settlement.SettlementStatus.PROCESSING, " +
            "s.transferId = :requestId, s.transferEventId = :eventId, s.payDate = :payDate, " +
            "s.transferAttempt = :nextAttempt, s.version = s.version + 1 " +
            "WHERE s.id = :id AND s.status = :from AND s.transferAttempt = :attempt")
    int startTransfer(@Param("id") Long id, @Param("from") SettlementStatus from, @Param("attempt") int attempt,
                      @Param("nextAttempt") int nextAttempt, @Param("requestId") String requestId,
                      @Param("eventId") UUID eventId, @Param("payDate") LocalDate payDate);

    /** PROCESSING → REQUESTED (이 X-Request-ID의 시도일 때만). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Settlement s SET s.status = com.yeogong.demo.settlement.SettlementStatus.REQUESTED, " +
            "s.version = s.version + 1 " +
            "WHERE s.id = :id AND s.transferId = :requestId " +
            "AND s.status = com.yeogong.demo.settlement.SettlementStatus.PROCESSING")
    int markRequested(@Param("id") Long id, @Param("requestId") String requestId);

    /**
     * PROCESSING → FAILED (이 X-Request-ID의 시도일 때만, 지급요청 메시지가 DLQ에 도착했을 때). X-Request-ID는 지우지 않는다 —
     * 관리자가 이니시스 송금결과와 대조할 때 쓴다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Settlement s SET s.status = com.yeogong.demo.settlement.SettlementStatus.FAILED, " +
            "s.lastTransferError = :reason, s.version = s.version + 1 " +
            "WHERE s.id = :id AND s.transferId = :requestId " +
            "AND s.status = com.yeogong.demo.settlement.SettlementStatus.PROCESSING")
    int markTransferFailed(@Param("id") Long id, @Param("requestId") String requestId, @Param("reason") String reason);

    /**
     * 관리자 결과 정정 — 조회 시점 상태({@code from})가 그대로일 때만 {@code to}로 바꾼다. reason이 null이면 기존 실패 사유를 둔다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE Settlement s SET s.status = :to, " +
            "s.lastTransferError = COALESCE(:reason, s.lastTransferError), s.version = s.version + 1 " +
            "WHERE s.id = :id AND s.status = :from")
    int overrideTransferResult(@Param("id") Long id, @Param("from") SettlementStatus from,
                               @Param("to") SettlementStatus to, @Param("reason") String reason);
}
