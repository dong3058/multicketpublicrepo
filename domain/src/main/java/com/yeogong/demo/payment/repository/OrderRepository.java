package com.yeogong.demo.payment.repository;

import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Order JPA 레포지토리.
 *
 * <p>PK는 {@code orderId}(Long, IDENTITY)이며
 * {@link JpaRepository#findById(Object)}로 직접 조회한다.
 *</p>
 */
public interface OrderRepository extends JpaRepository<Order, Long> {

    /**
     * orderId(Long PK) + 상태로 Order 조회.
     * PENDING 상태 주문만 처리해야 하는 confirmSuccess / batchFailIfPending 진입 시 사용한다.
     */
    Optional<Order> findByOrderIdAndTicketOrderStatus(Long orderId, TicketOrderStatus status);

    /**
     * 조건부 상태 전이 — 현재 상태가 {@code from}일 때만 {@code to}로 바꾸고 바뀐 행 수(0/1)를 돌려준다.
     *
     * <p>상태 변경 경로가 동시에 같은 주문을 읽고 둘 다 검사를 통과해도, 이 UPDATE는 행 잠금으로 순서가 정해지고
     * 나중 쪽은 바뀐 상태를 다시 확인해 0을 돌려받는다 — 재고 복원 같은 부수효과를 한 번만 실행하게 하는
     * 최종 방어선이다. 조건은 PK({@code order_id}) 일치라 PK 인덱스로 한 행만 찾고, 상태는 그 행에서만
     * 비교하므로 별도 인덱스가 필요 없다.</p>
     *
     * <p>영속성 컨텍스트를 비우지 않는다(clearAutomatically 미사용) — 호출부가 미리 읽어 둔 엔티티에 이어서
     * 도메인 메서드로 나머지 필드(금액·시각 등)를 바꾸고 커밋 시 함께 반영해야 하기 때문이다.</p>
     */
    @Modifying(flushAutomatically = true)
    @Query("UPDATE Order o SET o.ticketOrderStatus = :to WHERE o.orderId = :orderId AND o.ticketOrderStatus = :from")
    int updateStatusIfCurrent(@Param("orderId") Long orderId,
                              @Param("from") TicketOrderStatus from,
                              @Param("to") TicketOrderStatus to);

    @Query("SELECT o FROM Order o JOIN FETCH o.member m LEFT JOIN FETCH m.genreAssociations ga LEFT JOIN FETCH ga.genre WHERE o.orderId = :orderId")
    Optional<Order> findByIdWithMember(@Param("orderId") Long orderId);

    /** PortOne 웹훅으로 되돌아온 paymentId(= Order.paymentKey)로 orderId를 역조회한다. */
    @Query("SELECT o.orderId FROM Order o WHERE o.paymentKey = :paymentKey")
    Optional<Long> findOrderIdByPaymentKey(@Param("paymentKey") String paymentKey);

    /** orderId로 PortOne paymentId(= Order.paymentKey)를 조회한다 — PortOne 호출 직전에 사용. */
    @Query("SELECT o.paymentKey FROM Order o WHERE o.orderId = :orderId")
    Optional<String> findPaymentKeyByOrderId(@Param("orderId") Long orderId);

    /**
     * orderId가 해당 memberId 소유인지 확인한다.
     * confirm() 등 상태 변경성 부수효과(Redis 토큰 소비 등)를 일으키기 전, 가장 먼저
     * 저비용으로 소유권만 확인하는 용도로 사용한다.
     */
    boolean existsByOrderIdAndMember_Id(Long orderId, Long memberId);

    /**
     * paymentKey(사용자 대면 API에서 받는 paymentId)가 해당 memberId 소유인지 확인한다.
     * orderId를 먼저 조회하지 않아도 되는 읽기 전용 조회(예: 현금영수증 조회)에서 사용한다.
     */
    boolean existsByPaymentKeyAndMember_Id(String paymentKey, Long memberId);

    /**
     * 회원 탈퇴 제약 체크용 — 본인이 산 정상 예매(SUCCESS) 중 관람일이 아직 지나지 않은(당일 포함) 건의
     * 마지막 관람일. 없으면 빈 값. 결제대기(PENDING)/환불 진행중 건은 이 체크 대상이 아니다(별도 처리).
     */
    @Query("""
        SELECT MAX(o.enableDate) FROM Order o
        WHERE o.member.id = :memberId
          AND o.ticketOrderStatus = :status
          AND o.enableDate >= :fromDate
        """)
    Optional<LocalDateTime> findLastEnableDateByMemberId(@Param("memberId") Long memberId,
                                                         @Param("status") TicketOrderStatus status,
                                                         @Param("fromDate") LocalDateTime fromDate);

    /**
     * 창작자 탈퇴 제약 체크용 — 창작자가 등록한 공연에 관객이 산 정상 예매(SUCCESS) 중 관람일이 아직 지나지
     * 않은(당일 포함) 건의 마지막 관람일. 없으면 빈 값.
     */
    @Query("""
        SELECT MAX(o.enableDate) FROM Order o
        WHERE o.performance.member.id = :creatorId
          AND o.ticketOrderStatus = :status
          AND o.enableDate >= :fromDate
        """)
    Optional<LocalDateTime> findLastEnableDateByCreatorId(@Param("creatorId") Long creatorId,
                                                          @Param("status") TicketOrderStatus status,
                                                          @Param("fromDate") LocalDateTime fromDate);

    /**
     * PortOne 웹훅이 PENDING→SUCCESS를 확정하기 직전, 주문 소유 회원이 이미 탈퇴했는지 확인한다 — 탈퇴 후에도
     * 결제가 뒤늦게 완료 처리되는 것을 막기 위함(관리자 취소로 대체 처리). 탈퇴는 DELETED 전이 후 MQ 후처리에서
     * member row까지 하드 삭제되므로(orders.member_id FK 없음) "DELETED 상태"와 "row 없음" 둘 다 탈퇴로 본다 —
     * member를 조인하는 파생 쿼리로는 row가 사라진 경우를 잡지 못한다.
     */
    @Query("""
        SELECT CASE WHEN COUNT(o) > 0 THEN TRUE ELSE FALSE END FROM Order o
        WHERE o.orderId = :orderId
          AND o.member.id IS NOT NULL
          AND NOT EXISTS (SELECT m.id FROM Member m WHERE m.id = o.member.id AND m.memberStatus <> :deleted)
        """)
    boolean existsByOrderIdAndMemberWithdrawn(@Param("orderId") Long orderId, @Param("deleted") MemberStatus deleted);

    /**
     * 판매 이력(결제가 한 번이라도 확정된 주문, 이후 취소 포함)이 있는지 — KOPIS 전송 여부 변경 가드용
     * ({@code PerformanceUpdateService.validateKopisSendToggle}). 0원 주문도 확정 시 paidAt이 찍혀 포함된다.
     */
    boolean existsByPerformance_IdAndPaidAtIsNotNull(Long performanceId);

    @Query("SELECT COUNT(o) FROM Order o WHERE o.ticketDate.id IN :ticketDateIds AND o.ticketOrderStatus IN :statuses")
    long countByTicketDateIdInAndStatusIn(@Param("ticketDateIds") List<Long> ticketDateIds,
                                          @Param("statuses") List<TicketOrderStatus> statuses);

}
