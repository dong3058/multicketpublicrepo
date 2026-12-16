package com.yeogong.demo.performance.entity;

import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.*;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 공연의 판매 단위(시즌). 회차(TicketDate)·티켓 종류(TicketInfo)·할인(Discount)·총 좌석 수는 전부 시즌에
 * 속한다. 일반 공연은 시즌 1개로 끝나고, 오픈런 공연은 이전 시즌이 끝난 뒤의 날짜로 다음 시즌을 이어 붙인다.
 * 시즌은 예매 가능 일자(ticketOpenDate)가 지나면 더 이상 수정할 수 없다 — 이미 관객에게 공개된 가격·회차가
 * 바뀌지 않게 하기 위해서다. 바꾸고 싶으면(오픈런만) 새 시즌을 만든다.
 *
 * <p>목록·검색 쿼리가 조인 없이 동작하도록 {@link Performance}에 시작일·종료일·최저가·좌석 수를 비정규화해
 * 두고, 시즌을 만들거나 고칠 때 함께 갱신한다(PerformanceSeasonService).</p>
 */
@Entity
@Table(name = "performance_season",
        uniqueConstraints = @UniqueConstraint(name = "uq_performance_season_no", columnNames = {"performance_id", "season_no"}))
@Getter
@NoArgsConstructor
public class PerformanceSeason extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "performance_id", nullable = false)
    private Performance performance;

    @Column(name = "season_no", nullable = false)
    private int seasonNo;

    // 시즌 회차 중 가장 이른 날짜. 등록·수정 때 서버가 회차로 다시 계산한다(입력받지 않음).
    @Column(name = "start_date")
    private LocalDateTime startDate;

    // 시즌 회차 중 가장 늦은 날짜.
    @Column(name = "end_date")
    private LocalDateTime endDate;

    @Column(name = "ticket_open_date")
    private LocalDateTime ticketOpenDate;

    private Long amount;

    private boolean deleted = false;

    @Builder
    public PerformanceSeason(Performance performance, int seasonNo, LocalDateTime startDate,
                             LocalDateTime endDate, LocalDateTime ticketOpenDate, Long amount) {
        this.performance = performance;
        this.seasonNo = seasonNo;
        this.startDate = startDate;
        this.endDate = endDate;
        this.ticketOpenDate = ticketOpenDate;
        this.amount = amount;
    }

    /** 예매가 열렸는지 — 열린 시즌은 가격·회차·좌석 수를 바꿀 수 없다. */
    public boolean isTicketOpened(LocalDateTime now) {
        return ticketOpenDate != null && !now.isBefore(ticketOpenDate);
    }

    /** 요청 가격이 현재 값과 다른지. null은 "보내지 않음"이라 변경 없음으로 본다. */
    public boolean isAmountChanged(Long requested) {
        return requested != null && !requested.equals(amount);
    }

    /** 요청 예매 오픈일이 현재 값과 다른지. null은 "보내지 않음"이라 변경 없음으로 본다. */
    public boolean isTicketOpenDateChanged(LocalDateTime requested) {
        return requested != null && !requested.equals(ticketOpenDate);
    }

    /** 마지막 회차가 지났는지. 회차가 없는 시즌(endDate=null)은 끝나지 않은 것으로 본다. */
    public boolean isEnded(LocalDateTime now) {
        return endDate != null && endDate.isBefore(now);
    }

    public void updateSchedule(LocalDateTime startDate, LocalDateTime endDate, LocalDateTime ticketOpenDate) {
        this.startDate = startDate;
        this.endDate = endDate;
        this.ticketOpenDate = ticketOpenDate;
    }

    public void updateEndDate(LocalDateTime endDate) {
        this.endDate = endDate;
    }

    public void updateAmount(Long amount) {
        this.amount = amount;
    }

    public void softDelete() {
        this.deleted = true;
    }
}
