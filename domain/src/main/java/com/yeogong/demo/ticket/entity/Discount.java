package com.yeogong.demo.ticket.entity;

import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.exception.TicketException;
import jakarta.persistence.*;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.nio.charset.StandardCharsets;

@Entity
@Getter
@NoArgsConstructor
@Table(name = "discount")
public class Discount {

    /** 한 공연에 등록 가능한 할인 종류 최대 개수. 4→5(task.md 3번)에 이어 5에서 9로 상향. */
    public static final int MAX_COUNT = 9;

    /** 할인명 최대 바이트(UTF-8) 길이. */
    public static final int MAX_NAME_BYTES = 50;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 소속 시즌. 공연은 따로 들고 있지 않고 시즌을 거쳐 찾는다 — 공연 id를 함께 두면 시즌의 공연과 어긋날 수 있다.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "season_id")
    private PerformanceSeason season;

    // 할인 종류를 구분해 화면에 표시할 이름. nullable(기존 row 백필 없음).
    @Column(name = "discount_name")
    private String discountName;

    @Enumerated(EnumType.STRING)
    private DiscountType discountType;

    private String discountValue;

    private boolean deleted = false;

    @Builder
    public Discount(PerformanceSeason season, String discountName, DiscountType discountType, String discountValue) {
        this.season = season;
        this.discountName = discountName;
        this.discountType = discountType;
        this.discountValue = discountValue;
    }

    public void update(String discountName, DiscountType discountType, String discountValue) {
        this.discountName = discountName;
        this.discountType = discountType;
        this.discountValue = discountValue;
    }

    /** 주문에 적용할 수 있는 할인인지 — 삭제된 할인이나 다른 공연의 할인은 거부한다. */
    public void assertApplicableTo(Long performanceId) {
        if (isDeleted()) {
            throw new TicketException("유효하지 않은 할인입니다.");
        }
        if (season == null || !season.getPerformance().getId().equals(performanceId)) {
            throw new TicketException("해당 공연에 적용 가능한 할인이 아닙니다.");
        }
    }

    /**
     * 할인도 시즌 단위라 다른 시즌의 할인을 이 회차에 쓰지 못하게 막는다. 시즌이 없는 옛 할인·회차는 비교하지
     * 않는다.
     */
    public void assertApplicableToSeason(PerformanceSeason ticketDateSeason) {
        if (this.season != null && ticketDateSeason != null
                && !this.season.getId().equals(ticketDateSeason.getId())) {
            throw new TicketException("해당 회차에 적용 가능한 할인이 아닙니다.");
        }
    }

    public void softDelete() {
        this.deleted = true;
    }

    /**
     * 할인 값 유효성 검증.
     * - PERCENT: 0 이상 100 이하
     * - FIXED  : 0 이상, minTicketPrice 이하 (null이면 상한 미검증)
     */
    public static void validate(DiscountType type, String value, Long minTicketPrice) {
        long numericValue;
        try {
            numericValue = Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("할인 값은 숫자여야 합니다: " + value);
        }
        if (numericValue < 0) {
            throw new IllegalArgumentException("할인 값은 0 이상이어야 합니다.");
        }
        switch (type) {
            case PERCENT -> {
                if (numericValue > 100) {
                    throw new IllegalArgumentException(
                            "% 할인은 100을 초과할 수 없습니다: " + numericValue);
                }
            }
            case FIXED -> {
                if (minTicketPrice != null && numericValue > minTicketPrice) {
                    throw new IllegalArgumentException(
                            "고정 할인(" + numericValue + "원)이 최소 티켓 가격("
                            + minTicketPrice + "원)을 초과합니다.");
                }
            }
        }
    }

    /**
     * 할인명 유효성 검증 — 비어있지 않아야 하고, VARCHAR(n) 컬럼 길이(문자 수 기준)와 달리
     * UTF-8 바이트 기준으로 {@link #MAX_NAME_BYTES}를 넘지 않아야 한다(한글은 1자당 3바이트).
     */
    public static void validateName(String discountName) {
        if (discountName == null || discountName.isBlank()) {
            throw new IllegalArgumentException("할인명은 비어있을 수 없습니다.");
        }
        int byteLength = discountName.getBytes(StandardCharsets.UTF_8).length;
        if (byteLength > MAX_NAME_BYTES) {
            throw new IllegalArgumentException(
                    "할인명은 " + MAX_NAME_BYTES + "바이트를 초과할 수 없습니다: " + discountName);
        }
    }
}
