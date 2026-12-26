package com.yeogong.demo.ticket.repository;

import com.yeogong.demo.ticket.entity.TicketDate;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface TicketDateRepository extends JpaRepository<TicketDate, Long> {

    List<TicketDate> findBySeason_PerformanceId(Long performanceId);
    List<TicketDate> findBySeason_PerformanceIdAndDeletedFalseOrderByEnableDateDesc(Long performanceId);
    List<TicketDate> findBySeasonIdAndDeletedFalseOrderByEnableDateDesc(Long seasonId);
    void deleteBySeason_PerformanceId(Long performanceId);
    Optional<TicketDate> findBySeason_PerformanceIdAndEnableDate(Long performanceId, LocalDateTime enableDate);
    Optional<TicketDate> findByIdAndSeason_PerformanceId(Long id, Long performanceId);

    // 벌크 UPDATE는 조인을 쓸 수 없어 공연의 시즌을 서브쿼리로 고른다. 공연 삭제는 시즌을 먼저 삭제 표시하므로
    // 시즌의 deleted로 거르면 안 된다 — 거르면 한 건도 바뀌지 않는다.
    @Modifying
    @Query("UPDATE TicketDate td SET td.deleted = true " +
           "WHERE td.season.id IN (SELECT s.id FROM PerformanceSeason s WHERE s.performance.id = :performanceId) " +
           "AND td.deleted = false")
    void softDeleteAllByPerformanceId(@Param("performanceId") Long performanceId);

    @Query("SELECT MAX(td.enableDate) FROM TicketDate td WHERE td.season.performance.id = :id AND td.deleted = false AND td.enableDate >= :from")
    Optional<LocalDateTime> findMaxUpcomingEnableDate(@Param("id") Long id,
                                                      @Param("from") LocalDateTime from);

    /**
     * 예매 검증용 — 회차와 그 시즌·공연을 한 번의 조회로 읽는다(회차·공연을 따로 읽던 DB 왕복 1번을 줄임).
     * Performance.crewInfos가 즉시 로딩(EAGER)이라 함께 페치 조인한다 — 빠뜨리면 공연을 읽은 직후 출연진 SELECT가
     * 한 번 더 나간다. 티켓 단가까지 같은 쿼리에 붙이면 행이 출연진 수 × 단가 수로 불어나 출연진 목록(bag)에 중복이
     * 생기므로 단가는 따로 읽는다.
     */
    @Query("SELECT td FROM TicketDate td JOIN FETCH td.season s JOIN FETCH s.performance p LEFT JOIN FETCH p.crewInfos WHERE td.id = :id")
    Optional<TicketDate> findWithPerformanceById(@Param("id") Long id);

    /**
     * 호출부(TicketOrderTransactionService)는 애플리케이션 락 없이 부른다 — WHERE절의 잔여수량
     * 재검증(amountLeft >= qty) 자체가 동시 요청 간 유일한 정합성 가드다. 영향받은 행 수(0/1)가
     * 곧 성공 여부다.
     */
    // flushAutomatically: 이 UPDATE가 회차 행을 잠그므로, 같은 트랜잭션에 쌓인 다른 변경(주문·구매 로그 등)을
    // 먼저 DB에 내보내 둔다 — 그래야 잠금을 쥔 뒤에는 커밋만 남아 잠금 시간이 짧다.
    @Modifying(flushAutomatically = true)
    @Query("""
        UPDATE TicketDate td
        SET td.amountLeft = td.amountLeft - :qty
        WHERE td.id = :id AND td.amountLeft > 0 AND td.amountLeft >= :qty
    """)
    int decreaseAmountLeft(@Param("id") Long id, @Param("qty") long qty);

    /**
     * 결제 실패/취소 시 재고를 되돌리되 회차가 속한 시즌의 총 좌석 수를 넘어서는 복원은 막는다 — 이 경로는
     * 구매 시의 회차 락 밖(웹훅/취소 처리)에서 호출되므로, 같은 주문이 중복 처리돼 두 번 복원을
     * 시도해도 총량을 초과해 잔여수량이 부풀려지지 않도록 하는 안전장치다.
     */
    // flushAutomatically: decreaseAmountLeft와 같은 이유 — 잠금 전에 다른 변경을 먼저 내보낸다.
    @Modifying(flushAutomatically = true)
    @Query("""
        UPDATE TicketDate td
        SET td.amountLeft = td.amountLeft + :qty
        WHERE td.id = :id
          AND td.amountLeft + :qty <= (SELECT s.amount FROM PerformanceSeason s WHERE s.id = td.season.id)
    """)
    int increaseAmountLeft(@Param("id") Long id, @Param("qty") long qty);

    /**
     * 회원(창작자) 탈퇴 제약 체크용 — 본인이 등록한 공연 중 현재 시점에 예매 가능한(잔여수량 있고
     * 관람일이 지나지 않은) 회차의 마지막 관람일. 없으면 빈 값. 탈퇴 가능일 안내에 쓴다.
     */
    @Query("""
        SELECT MAX(td.enableDate) FROM TicketDate td
        WHERE td.season.performance.member.id = :creatorId
          AND td.season.performance.deleted = false
          AND td.deleted = false
          AND td.enableDate > :now
          AND td.amountLeft > 0
        """)
    Optional<LocalDateTime> findLastBookableEnableDateByCreatorId(@Param("creatorId") Long creatorId,
                                                                  @Param("now") LocalDateTime now);

    /** 정산 생성 배치가 회차 정산 row를 만든 뒤 정산 완료로 표시한다(Writer 청크 트랜잭션에 합류). */
    @Modifying
    @Query("UPDATE TicketDate td SET td.settledAt = :settledAt WHERE td.id IN :ids AND td.settledAt IS NULL")
    int markSettled(@Param("ids") Collection<Long> ids, @Param("settledAt") LocalDateTime settledAt);
}
