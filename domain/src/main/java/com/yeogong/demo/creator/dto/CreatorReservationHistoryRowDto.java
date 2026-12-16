package com.yeogong.demo.creator.dto;

import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.ticket.TicketType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * task.md 1번 + (추가 지시 2번) — 창작자 전체 예매자 통합 목록(공연 하나로 좁히지 않는 화면) 전용
 * 응답 행. 기존 {@link CreatorReservationRowDto}(회차별 간략 리스트/공연 단위 전체 내역이 공유하는
 * DTO)와는 별도로 만들었다 — 이 화면만 필요한 필드(결제수단, 공연일까지 남은 시간)와 정렬 옵션이
 * 생기면서 응답 계약 자체를 분리하는 편이 기존 두 화면(회차별 간략 리스트, 공연 단위 전체
 * 예매+취소 내역)에 영향을 주지 않는다.
 */
@Getter
public class CreatorReservationHistoryRowDto {

    @Schema(description = "주문 ID")
    private final Long orderId;

    @Schema(description = "공연 ID")
    private final Long performanceId;

    @Schema(description = "공연명")
    private final String performanceTitle;

    @Schema(description = "공연 포스터 이미지 URL")
    private final String posterUrl;

    @Schema(description = "공연 장르 목록(최대 5개) — 이 행 하나를 만드는 예매/취소 내역이 아니라 " +
            "공연 자체에 설정된 장르")
    private List<GenreType> genres = List.of();

    @Schema(description = "장소명")
    private final String venueName;

    @Schema(description = "공연 시간(회차 일시) — 실제 관람일이며 예매(주문)한 날짜가 아니다")
    private final LocalDateTime enableDate;

    @Schema(description = "예매 상태 (SUCCESS/CANCEL 등)")
    private final TicketOrderStatus ticketOrderStatus;

    @Schema(description = "예매자 이름 — 예매 시 입력한 예매자명(buyerName). 예매자명 기록 이전의 과거 주문은 null", nullable = true)
    private final String reserverName;

    @Schema(description = "매수 — 해당 주문의 티켓 수량 합계(예매 시점 원래 수량, 취소 주문도 원래 매수)")
    private final Long ticketCount;

    @Schema(description = "좌석 타입 — 현재 '일반'으로 고정")
    private final TicketType seatType = TicketType.NORMAL;

    @Schema(description = "예매자 연락처 (마스킹) — 예매 시 입력한 예매자 연락처(buyerPhoneNumber). 값이 없는 과거 주문은 \"****\"", example = "***-****-5678")
    private final String reserverPhone;

    @Schema(description = "결제수단 — 결제 확정 시점에 저장된 값. 무료 주문이거나 조회 시점에 " +
            "확정 전이었던 과거 주문은 null일 수 있음", example = "카드")
    private final String paymentMethod;

    @Schema(description = "공연 날짜까지 남은 일수(D-day) — 오늘이 회차 당일이면 0, 이미 지난 회차면 음수")
    private final Long daysUntilPerformance;

    @Schema(description = "주문 회차가 속한 시즌 ID. 시즌이 없는 주문이면 null")
    private Long seasonId;

    @Schema(description = "주문 회차가 속한 시즌 번호(1부터, 표기용). 시즌이 없는 주문이면 null", example = "2")
    private Integer seasonNo;

    public CreatorReservationHistoryRowDto(Long orderId, Long performanceId, String performanceTitle,
                                            String posterUrl, String venueName, LocalDateTime enableDate,
                                            TicketOrderStatus ticketOrderStatus, String reserverName,
                                            Long ticketCount, String reserverPhone, String paymentMethod) {
        this.orderId = orderId;
        this.performanceId = performanceId;
        this.performanceTitle = performanceTitle;
        this.posterUrl = posterUrl;
        this.venueName = venueName;
        this.enableDate = enableDate;
        this.ticketOrderStatus = ticketOrderStatus;
        this.reserverName = reserverName;
        this.ticketCount = ticketCount;
        this.reserverPhone = maskPhone(reserverPhone);
        this.paymentMethod = paymentMethod;
        this.daysUntilPerformance = enableDate != null
                ? ChronoUnit.DAYS.between(LocalDate.now(), enableDate.toLocalDate())
                : null;
    }

    // 시즌(seasonId/seasonNo)까지 받는 프로젝션용 생성자 — 기존 생성자를 쓰는 곳(테스트 등)은 그대로 둔다.
    public CreatorReservationHistoryRowDto(Long orderId, Long performanceId, String performanceTitle,
                                            String posterUrl, String venueName, LocalDateTime enableDate,
                                            TicketOrderStatus ticketOrderStatus, String reserverName,
                                            Long ticketCount, String reserverPhone, String paymentMethod,
                                           Long seasonId, Integer seasonNo) {
        this(orderId, performanceId, performanceTitle, posterUrl, venueName, enableDate, ticketOrderStatus, reserverName, ticketCount, reserverPhone, paymentMethod);
        this.seasonId = seasonId;
        this.seasonNo = seasonNo;
    }

    /**
     * DB 프로젝션 이후 공연별 장르 목록을 batch로 채운다(공연 하나에 장르가 여러 개 붙을 수 있어
     * 메인 집계 쿼리에 그대로 join하면 카운트 집계가 fan-out으로 깨지므로,
     * {@code OrderAdvanceRepositoryImpl.getOrderList}의 TicketInfo 2차 쿼리 조립과 같은 패턴으로
     * 별도 쿼리 후 여기서 채운다).
     */
    public void assignGenres(List<GenreType> genres) {
        this.genres = genres != null ? genres : List.of();
    }

    private static String maskPhone(String phone) {
        if (phone == null || phone.isBlank()) return "****";
        String digits = phone.replaceAll("\\D", "");
        if (digits.length() < 4) return "****";
        return "***-****-" + digits.substring(digits.length() - 4);
    }
}
