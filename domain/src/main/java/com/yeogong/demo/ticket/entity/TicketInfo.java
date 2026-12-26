package com.yeogong.demo.ticket.entity;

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
    // 소속 시즌. 공연은 따로 들고 있지 않고 시즌을 거쳐 찾는다 — 공연 id를 함께 두면 시즌의 공연과 어긋날 수 있다.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "season_id")
    private PerformanceSeason season;
    @Column(length = TicketType.MAX_LENGTH)
    private String ticketType;
    private Long price;
    private boolean deleted = false;

    @Builder
    public TicketInfo(PerformanceSeason season, String ticketType, Long price) {
        this.season = season;
        this.ticketType = ticketType;
        this.price = price;
    }

    public void update(String ticketType, Long price) {
        this.ticketType = ticketType;
        this.price = price;
    }

    /**
     * 등록·수정할 수 있는 티켓 종류인지 확인한다. 저장 형식은 자유 텍스트지만 지금은 기본 종류만 받는다 — v1·v2
     * 응답의 ticketType은 여태 "NORMAL"뿐이었으므로, 창작자가 정한 이름을 받기 시작하면 기존 클라이언트가 모르는 값을
     * 받게 된다. 종류를 열 때는 이 검사를 빈 값·길이({@link TicketType#MAX_LENGTH}) 검사로 바꾼다.
     */
    public static void validateType(String ticketType) {
        if (!TicketType.NORMAL.equals(ticketType)) {
            throw new IllegalArgumentException("등록할 수 없는 티켓 종류(ticketType)입니다: " + ticketType);
        }
    }

    public void softDelete() {
        this.deleted = true;
    }
}
