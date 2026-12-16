package com.yeogong.demo.ticket.entity;

import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.ticket.TicketType;
import jakarta.persistence.*;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor
@Entity
@Table(name = "ticket_info")
public class TicketInfo {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "performance_id")
    private Performance performance;
    // 소속 시즌. performance_id는 공연 단위 조회(통계·삭제 등)를 조인 없이 하려고 함께 둔 비정규화 값이다.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "season_id")
    private PerformanceSeason season;
    @Enumerated(EnumType.STRING)
    private TicketType ticketType;
    private Long price;
    private boolean deleted = false;

    @Builder
    public TicketInfo(Performance performance, PerformanceSeason season, TicketType ticketType, Long price) {
        this.performance = performance;
        this.season = season;
        this.ticketType = ticketType;
        this.price = price;
    }

    public void update(TicketType ticketType, Long price) {
        this.ticketType = ticketType;
        this.price = price;
    }

    public void softDelete() {
        this.deleted = true;
    }
}
