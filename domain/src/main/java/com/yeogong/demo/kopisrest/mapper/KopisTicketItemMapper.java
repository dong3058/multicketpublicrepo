package com.yeogong.demo.kopisrest.mapper;

import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.kopisrest.dto.TicketListItem;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.performance.CrewInfo;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.CastStaff;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 티켓 "1매"(예매 또는 취소) → kopisrest {@code ticketList} item 매핑. 필드 정의는 rules.pdf
 * (공연예술통합전산망 운영정책 [붙임 2]/[붙임 4]) 기준이다.
 *
 * <p>운영정책상 {@code ntssNmrsSm}은 항상 1이고(주문 단위가 아니라 티켓 단위), {@code ticketInnb}는
 * 같은 주문 안에서도 티켓마다 달라야 한다 — 그래서 이 메서드는 {@link Order} 1건이 아니라
 * {@link TicketPurChaseLog} 1행이 나타내는 티켓 묶음 중 "한 장"을 받는다
 * ({@code KopisTicketExtractionService.buildItems}가 {@code TicketPurChaseLog.originalCount}
 * 기준으로 주문의 구매 로그를 1매 단위로 펼쳐서 호출 — 예매/취소 둘 다 같은 메서드, 같은
 * {@code originalCount} 기준이라 두 이벤트의 {@code ticketInnb} 채번이 항상 일치한다).</p>
 *
 * <p>금액({@code amount})은 호출부가 정가(unitPrice) 비례로 배분해 넘긴다 — 운영정책([붙임 1] 3호)이
 * "취소결제금액은 예매금액과 동일해야 한다"고 명시하므로, 취소(2) 호출도 예매 때와 같은 배분 결과를
 * 그대로 받는다(실제 환불액이 정책상 비율로 달라도 상관없다).</p>
 *
 * <p>{@code prfOriginator}/{@code singleSale}/{@code awards}는 창작자가 KOPIS 전송 on일 때 선택
 * 입력한 값({@code Performance})을 쓰고, 비어 있으면 운영정책 기본값으로 보낸다. {@code visitPrf}
 * (내한공연여부)는 이 앱 공연에 해당이 없어 항상 "N"이다.</p>
 */
@Component
public class KopisTicketItemMapper {

    private static final DateTimeFormatter PRFDT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter NTSSDT_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter YYYYMMDD_FMT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final String UNSPECIFIED_SALE_DT = "9999-12-31 12:00:00";
    private static final String UNSPECIFIED_PRF_PD_TO = "99991231";

    /**
     * @param order       추출 대상 주문
     * @param purchaseLog 이 한 장의 티켓이 속한 구매 로그(권종/단가 스냅샷)
     * @param ticketInnb  이 한 장의 티켓 고유번호(호출부가 orderId+순번으로 채번)
     * @param amount      이 한 장에 배분된 결제금액(정가 비례 배분, 반올림 오차는 마지막 장이 흡수)
     * @param ntssOrCancl "1"(예매) 또는 "2"(취소)
     */
    public TicketListItem toTicketListItem(Order order, TicketPurChaseLog purchaseLog, String ticketInnb,
                                            long amount, String ntssOrCancl) {
        Performance performance = order.getPerformance();
        Member member = order.getMember();
        TicketDate ticketDate = order.getTicketDate();
        LocalDateTime enableDate = order.getEnableDate();
        LocalDateTime eventAt = "2".equals(ntssOrCancl) ? order.getCancelAt() : order.getPaidAt();
        long discountPerTicket = purchaseLog.getUnitPrice() - amount;

        return TicketListItem.builder()
                .fcltyPerfCode(performanceCode(performance))
                .mt10Id(venueCode(performance))
                .mt10Nm(venueName(performance))
                .mt13Id(venueCode(performance)) // 공연장을 더 세분화해 저장하지 않아 공연시설코드와 동일(운영정책 [붙임 2] "공연장 1개인 경우" 허용 규칙)
                .mt13Nm(venueName(performance))
                .prfDt(format(enableDate, PRFDT_FMT))
                .prfNm(performance != null ? performance.getTitle() : "")
                .prfTime(ticketDate != null ? String.valueOf(ticketDate.getId()) : "") // 공연회차 고유번호(텍스트 아님) — TicketDate.id를 회차 코드로 사용
                .ticketInnb(ticketInnb)
                .ntssDt(format(eventAt, NTSSDT_FMT))
                .ntssOrCancl(ntssOrCancl)
                .ntssNmrsSm(1L)
                .ntssAmountSm(amount)
                .sexdstn(resolveSexdstn(member))
                .age(resolveAge(member))
                .prfPdFrom(resolvePrfPdFrom(performance))
                .prfPdTo(resolvePrfPdTo(performance))
                .prfRuntime(performance != null && performance.getRunTime() != null ? performance.getRunTime() : "미정")
                .ntssMthdCode(resolveMthdCode(order))
                .ntssMthdNm(resolveMthdName(order))
                .setleMnSeCode(resolveSettleCode(order))
                .setleMnSeNm(resolveSettleName(order))
                .dscntAmout(discountPerTicket)
                .dscntKndCode(discountPerTicket > 0 ? "03" : "00") // 전부 공연 자체 할인(자체할인), 없으면 00(미적용)
                .dscntKndNm(discountPerTicket > 0 && order.getAppliedDiscountName() != null ? order.getAppliedDiscountName() : "미적용")
                .sheetPrice(purchaseLog.getUnitPrice())
                .seatNo("") // 좌석 지정 판매 없음(전석 자유/수량제)
                .genreNm(resolveGenreNm(performance))
                .genreNmDetail(resolveGenreNmDetail(performance))
                .areaNm(performance != null && performance.getArea() != null ? performance.getArea().getKoreanName() : "")
                .prfDetailInfo(performance != null && performance.getSynopsis() != null && !performance.getSynopsis().isBlank()
                        ? performance.getSynopsis() : "작품설명 없음")
                .prfCast(resolveCrewNames(performance, CastStaff.CAST, "출연진 없음"))
                .prfCrew(resolveCrewNames(performance, CastStaff.STAFF, "제작진 없음"))
                .entrpsNm(performance != null && performance.getOrganizer() != null && !performance.getOrganizer().isBlank()
                        ? performance.getOrganizer() : "기획제작사 없음")
                .prfOriginator(textOrDefault(performance != null ? performance.getPrfOriginator() : null, "극작가 없음"))
                .awards(textOrDefault(performance != null ? performance.getAwards() : null, "수상실적 없음"))
                .prfAge(resolvePrfAge(performance))
                .chilPrf(hasGenre(performance, GenreType.CHILDREN_FAMILY) ? "Y" : "N")
                .festival(hasGenre(performance, GenreType.FESTIVAL) ? "Y" : "N")
                .visitPrf("N") // 내한공연은 이 앱 공연에 해당 없음 — 항상 N
                .openRun(performance != null && Boolean.TRUE.equals(performance.getIsOpenRun()) ? "Y" : "N")
                .singleSale(performance != null && Boolean.TRUE.equals(performance.getSingleSale()) ? "Y" : "N")
                .seatReservat(performance != null && performance.getTicketAmount() != null
                        ? String.valueOf(performance.getTicketAmount()) : "0") // 판매좌석수(전체 티켓 수량)
                .startSaleDt(performance != null ? formatSaleDt(performance.getTicketOpenDate()) : UNSPECIFIED_SALE_DT)
                .endSaleDt(performance != null ? formatSaleDt(performance.getEnd_date()) : UNSPECIFIED_SALE_DT) // 오픈런(종료일 없음)이면 자동으로 미지정 센티널
                .seatPrice(purchaseLog.getTicketType() + "-" + purchaseLog.getUnitPrice())
                .relateUrl(performance != null && !performance.getTicketLinks().isEmpty()
                        ? performance.getTicketLinks().get(0) : "") // 예매처 링크가 여러 개면 대표 1개(첫 번째)
                .build();
    }

    /** 공연코드(fcltyPerfCode)/공연코드(mt20Id, 집계용과 동일 체계) — 전송사업자(우리) 자체 부여 코드. */
    private String performanceCode(Performance performance) {
        return performance != null ? "P" + performance.getId() : "";
    }

    /** 공연시설/공연장 코드 — 별도 시설 엔티티가 없어 공연장명에서 결정적으로 파생한 자체 코드를 쓴다. */
    private String venueCode(Performance performance) {
        if (performance == null || performance.getVenue_name() == null) return "";
        return "V" + Integer.toHexString(performance.getVenue_name().hashCode());
    }

    private String venueName(Performance performance) {
        return performance != null && performance.getVenue_name() != null ? performance.getVenue_name() : "";
    }

    private String resolveSexdstn(Member member) {
        if (member == null || member.getGender() == null) return "0";
        return switch (member.getGender()) {
            case MALE -> "1";
            case FEMALE -> "2";
            case NONE -> "0";
        };
    }

    private String resolveAge(Member member) {
        if (member == null || member.getYear() == null) return "0000";
        return String.valueOf(member.getYear());
    }

    /**
     * 결제수단코드(setleMnSeCode, A-21) — {@link com.yeogong.demo.payment.service.PaymentMethodLabelResolver}가
     * 만드는 한글 라벨을 운영정책 코드 체계로 변환한다. 무료 주문(결제수단 없음)은 "초대권은 현금"
     * 규칙(kopisDev.pdf 2.1절 예시)을 따라 현금(01)으로 본다.
     */
    private String resolveSettleCode(Order order) {
        String method = order.getPaymentMethod();
        if (method == null) return "01"; // 무료 공연(결제 자체가 없음) — 초대권과 동일하게 현금 처리
        if (method.equals("카드")) return "02";
        if (method.equals("상품권")) return "03";
        if (method.equals("계좌이체") || method.equals("가상계좌")) return "04";
        if (method.startsWith("간편결제")) return "05";
        return "99";
    }

    private String resolveSettleName(Order order) {
        return order.getPaymentMethod() != null ? order.getPaymentMethod() : "현금";
    }

    /**
     * 공연장르(genreNm) — 대표 장르({@link #representativeGenre})를 KOPIS 장르분류([붙임 4])로 바꾼다.
     * 그대로 대응되지 않는 유형(아동가족극/실험창작극/학교공연/페스티벌)은 가장 가까운 분류로 근사한다 —
     * chilPrf/festival 플래그가 각각 아동/축제 성격을 별도로 표시한다.
     */
    private String resolveGenreNm(Performance performance) {
        GenreType genreType = representativeGenre(performance);
        if (genreType == null) return "기타";
        return switch (genreType) {
            case PLAY, EXPERIMENTAL, SCHOOL, CHILDREN_FAMILY -> "연극";
            case MUSICAL -> "뮤지컬";
            case CLASSICAL -> "서양음악(클래식)";
            case KOREAN_TRADITIONAL -> "한국음악(국악)";
            case POPULAR_MUSIC -> "대중음악";
            case DANCE -> "무용(서양/한국)";
            case CIRCUS_MAGIC -> "서커스/마술";
            case COMPLEX, FESTIVAL -> "복합";
            case FREE, DAEHAKRO -> "기타"; // representativeGenre가 고르지 않는다 — switch 완전성용
        };
    }

    /**
     * 공연세부장르(genreNmDetail) — 이 앱의 장르 분류명(GenreType.koreanName, 예: "아동가족극")을
     * 그대로 보낸다. KOPIS 대분류 근사값은 genreNm이 담당한다. 필드가 단일 텍스트라 대표 장르 1개만
     * 보낸다 — resolveGenreNm과 같은 장르를 써야 대분류/세부장르가 서로 어긋나지 않는다.
     */
    private String resolveGenreNmDetail(Performance performance) {
        GenreType genreType = representativeGenre(performance);
        return genreType != null ? genreType.getKoreanName() : "기타";
    }

    /**
     * 대표 장르 — 등록 순서상 첫 번째 장르. 무료공연(FREE)/대학로공연(DAEHAKRO)은 장르가 아니라 공연 성격
     * 표시라 건너뛴다. 남는 장르가 없으면 null.
     */
    private GenreType representativeGenre(Performance performance) {
        if (performance == null) return null;
        return performance.getGenreAssociations().stream()
                .map(ga -> ga.getGenre().getGenreType())
                .filter(type -> type != GenreType.FREE && type != GenreType.DAEHAKRO)
                .findFirst()
                .orElse(null);
    }

    /** 공연등급(prfAge, A-36) — 텍스트 기대값("15세 이상", "전체")에 맞춘다. 0 또는 null은 연령 제한 없음. */
    private String resolvePrfAge(Performance performance) {
        if (performance == null || performance.getAgeLimit() == null || performance.getAgeLimit() <= 0) {
            return "전체";
        }
        return performance.getAgeLimit() + "세 이상";
    }

    /**
     * 예매/취소방식(ntssMthdCode, A-19) — 주문 시 클라이언트가 보낸 예매 경로. 취소도 같은 값을 쓴다
     * (취소 경로는 따로 저장하지 않음). reservation_channel 컬럼 추가 전 주문(null)은 99(기타).
     */
    private String resolveMthdCode(Order order) {
        return order.getReservationChannel() != null ? order.getReservationChannel().getKopisCode() : "99";
    }

    private String resolveMthdName(Order order) {
        return order.getReservationChannel() != null ? order.getReservationChannel().getKoreanName() : "기타";
    }

    private boolean hasGenre(Performance performance, GenreType target) {
        if (performance == null) return false;
        return performance.getGenreAssociations().stream()
                .anyMatch(ga -> ga.getGenre().getGenreType() == target);
    }

    private String resolveCrewNames(Performance performance, CastStaff role, String emptyFallback) {
        if (performance == null || performance.getCrewInfos().isEmpty()) return emptyFallback;
        String names = performance.getCrewInfos().stream()
                .filter(c -> c.getCastStaff() == role)
                .map(CrewInfo::getName)
                .reduce((a, b) -> a + ", " + b)
                .orElse("");
        return names.isBlank() ? emptyFallback : names;
    }

    /** 공연시작일(A-16) — 시작일이 없으면 등록일(운영정책 [붙임 2]). 둘 다 없으면 빈 값. */
    private String resolvePrfPdFrom(Performance performance) {
        if (performance == null) return "";
        LocalDateTime startDate = performance.getStart_date() != null
                ? performance.getStart_date() : performance.getCreateDate();
        return format(startDate, YYYYMMDD_FMT);
    }

    /** 공연종료일(A-17) — 종료일 미지정(오픈런 등)이면 {@value #UNSPECIFIED_PRF_PD_TO}(운영정책 [붙임 2]). */
    private String resolvePrfPdTo(Performance performance) {
        if (performance == null || performance.getEnd_date() == null) return UNSPECIFIED_PRF_PD_TO;
        return format(performance.getEnd_date(), YYYYMMDD_FMT);
    }

    private String textOrDefault(String value, String fallback) {
        return value != null && !value.isBlank() ? value : fallback;
    }

    private String format(LocalDateTime value, DateTimeFormatter formatter) {
        return value != null ? value.format(formatter) : "";
    }

    private String formatSaleDt(LocalDateTime value) {
        return value != null ? value.format(NTSSDT_FMT) : UNSPECIFIED_SALE_DT;
    }
}
