package com.yeogong.demo.ticket.entity;

import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.ticket.TicketType;
import jakarta.persistence.*;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 구매 항목별 로그. {@code TicketInfo}(공연의 티켓 타입·가격 마스터)를 FK로 참조하지 않고
 * 구매 시점의 {@link #unitPrice}/{@link #ticketType}을 그대로 복사해 스냅샷으로 저장한다 —
 * (1) 매출/타입별 통계(getOrderAggsForSummary 등)가 ticket_info 조인 없이 이 테이블만으로 집계되고,
 * (2) 크리에이터가 이후 TicketInfo 가격을 바꿔도(오픈런 가격 변경 배치 등) 과거 주문의 매출 집계가
 * 그 변경에 영향받지 않는다 — "그때 얼마에 팔렸는가"가 항상 정확히 보존된다. TicketInfo가
 * 삭제/변경돼도 이 로그는 독립적으로 남는다(정규화라면 참조 무결성으로 막혔을 상황이지만, 여기서는
 * 통계 조회 단순화가 이 트레이드오프의 가치가 크다고 판단).
 */
@Entity
@Getter
@NoArgsConstructor
public class TicketPurChaseLog {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    private Order order;

    private Long unitPrice;

    @Enumerated(EnumType.STRING)
    private TicketType ticketType;

    /** 재고 복원 처리를 위해 취소·결제 실패 시 0으로 초기화된다({@link #updateCount}) — "지금 유효한 수량". */
    private Long count;

    /**
     * 생성 시점의 {@link #count} 스냅샷 — {@link #updateCount}가 호출돼도 절대 바뀌지 않는다.
     * KOPIS 데이터 송신(kopisrest)이 취소된 주문도 "원래 몇 장이었는지" 알아야 하는데(운영정책상
     * 취소도 예매 때와 동일하게 티켓 1매 단위로 보고해야 함), {@link #count}는 취소 시 0으로
     * 리셋돼 버려 쓸 수 없다 — 그래서 별도 불변 스냅샷을 둔다. 이 필드 외의 기존 로직(재고 복원,
     * 매출 통계)은 전부 {@link #count}를 그대로 쓰고 이 필드는 전혀 참조하지 않는다(순수 추가라
     * 기존 동작에 영향 없음).
     */
    private Long originalCount;

    @Builder
    public TicketPurChaseLog(Order order, Long unitPrice, TicketType ticketType, Long count) {
        this.order = order;
        this.unitPrice = unitPrice;
        this.ticketType = ticketType;
        this.count = count;
        this.originalCount = count;
    }

    public void updateCount(Long count) {
        this.count = count;
    }
}
