package com.yeogong.demo.ticket.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import jakarta.persistence.*;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Entity
@Getter
@NoArgsConstructor
public class TicketDate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    // 소속 시즌. 공연은 따로 들고 있지 않고 시즌을 거쳐 찾는다 — 공연 id를 함께 두면 시즌의 공연과 어긋날 수 있다.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "season_id")
    private PerformanceSeason season;
    private LocalDateTime enableDate;
    private Long amountLeft;
    private boolean deleted = false;
    // 정산 생성 배치가 이 회차의 정산을 마친 시각. null이면 아직 정산 전 — 배치는 지난 회차 중 이 값이 null인 것만 고른다.
    // 판매가 없던 회차도 채워 두어야 다음 배치가 다시 훑지 않는다.
    @Column(name = "settled_at")
    private LocalDateTime settledAt;

    @Builder
    public TicketDate(PerformanceSeason season, LocalDateTime enableDate, Long amountLeft) {
        this.season = season;
        this.enableDate = enableDate;
        this.amountLeft = amountLeft;
    }

    /**
     * 이 회차의 공연(시즌이 없으면 null). 시즌은 지연 로딩이라 트랜잭션 밖에서 쓰려면 시즌까지 함께 읽어 둔 회차
     * (TicketDatePort.findWithPerformanceById)여야 한다.
     */
    @JsonIgnore
    public Performance getPerformance() {
        return season == null ? null : season.getPerformance();
    }

    /**
     * 일반 공연의 회차 일시(enableDates)에 완전히 같은 일시가 두 번 있으면 거부한다(같은 날 다른 시각은 허용).
     * ticket_date에는 (공연, 일시) 유니크 제약이 없어, 중복이면 같은 시간 회차가 두 개 생기고 각각 좌석 수만큼
     * 따로 팔려 초과 판매가 된다. 공연 등록·수정 진입부에서 호출한다.
     */
    public static void assertNoDuplicateEnableDates(List<LocalDateTime> enableDates) {
        if (enableDates == null) return;
        Set<LocalDateTime> seen = new HashSet<>();
        for (LocalDateTime enableDate : enableDates) {
            if (enableDate != null && !seen.add(enableDate)) {
                throw new IllegalArgumentException("같은 일시의 회차를 중복으로 등록할 수 없습니다: " + enableDate);
            }
        }
    }

    public void softDelete() {
        this.deleted = true;
    }

    public void updateEnableDate(LocalDateTime enableDate) {
        this.enableDate = enableDate;
    }

    /** 시즌 좌석 수가 바뀔 때 — 이미 팔린(선점된) 수량은 그대로 두고 잔여 수량만 새 좌석 수 기준으로 다시 잡는다. */
    public void changeCapacity(long oldAmount, long newAmount) {
        long taken = oldAmount - this.amountLeft;
        if (newAmount < taken) {
            throw new IllegalArgumentException(
                    "이미 예매된 수량(" + taken + "매)보다 적게 좌석 수를 줄일 수 없습니다: " + enableDate);
        }
        this.amountLeft = newAmount - taken;
    }

    public void deductAmountLeft(Long qty) {
        if (this.amountLeft < qty) {
            throw new IllegalStateException("잔여 티켓이 부족합니다.");
        }
        this.amountLeft -= qty;
    }

    public void restoreAmountLeft(Long qty) {
        this.amountLeft += qty;
    }
}
