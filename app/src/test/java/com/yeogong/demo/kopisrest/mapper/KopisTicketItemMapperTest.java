package com.yeogong.demo.kopisrest.mapper;

import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.kopisrest.dto.TicketListItem;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.ReservationChannel;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.ticket.DiscountType;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.entity.Discount;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("KopisTicketItemMapper")
class KopisTicketItemMapperTest {

    private final KopisTicketItemMapper mapper = new KopisTicketItemMapper();

    @Test
    @DisplayName("예매(1) — 티켓 1매(purchaseLog+ticketInnb+배분금액)를 1행으로, paidAt 기준으로 매핑한다")
    void toTicketListItem_paidEvent_mapsFromPaidAt() {
        Member member = member(Gender.MALE, 1995);
        Performance performance = performance();
        Order order = order(member, performance, TicketOrderStatus.SUCCESS);
        ReflectionTestUtils.setField(order, "orderId", 42L);
        ReflectionTestUtils.setField(order, "paidAt", LocalDateTime.of(2026, 3, 10, 13, 30));
        ReflectionTestUtils.setField(order, "cancelAt", LocalDateTime.of(2026, 3, 20, 9, 0));
        ReflectionTestUtils.setField(order, "enableDate", LocalDateTime.of(2026, 4, 1, 19, 0));

        TicketPurChaseLog log = TicketPurChaseLog.builder()
                .order(order).unitPrice(9_000L).ticketType(TicketType.NORMAL).count(2L).build();

        TicketListItem item = mapper.toTicketListItem(order, log, "42-1", 8_500L, "1", null);

        assertThat(item.getNtssOrCancl()).isEqualTo("1");
        assertThat(item.getNtssDt()).isEqualTo("2026-03-10 13:30:00"); // paidAt
        assertThat(item.getTicketInnb()).isEqualTo("42-1");
        assertThat(item.getNtssNmrsSm()).isEqualTo(1L); // 운영정책상 항상 1
        assertThat(item.getNtssAmountSm()).isEqualTo(8_500L); // 호출부가 배분한 1매분 금액
        assertThat(item.getDscntAmout()).isEqualTo(500L); // unitPrice(9000) - amount(8500)
        assertThat(item.getSheetPrice()).isEqualTo(9_000L);
        assertThat(item.getSexdstn()).isEqualTo("1");
        assertThat(item.getAge()).isEqualTo("1995");
        assertThat(item.getAreaNm()).isEqualTo("서울특별시");
        assertThat(item.getOpenRun()).isEqualTo("N");
        assertThat(item.getMt10Id()).isNotEmpty();
        assertThat(item.getMt10Nm()).isEqualTo("테스트 공연장");
    }

    @Test
    @DisplayName("취소(2) — 같은 메서드를 ntssOrCancl=2로 호출하면 cancelAt 기준으로 매핑된다")
    void toTicketListItem_cancelEvent_mapsFromCancelAt() {
        Member member = member(Gender.FEMALE, 2000);
        Performance performance = performance();
        Order order = order(member, performance, TicketOrderStatus.CANCEL);
        ReflectionTestUtils.setField(order, "orderId", 7L);
        ReflectionTestUtils.setField(order, "paidAt", LocalDateTime.of(2026, 3, 1, 10, 0));
        ReflectionTestUtils.setField(order, "cancelAt", LocalDateTime.of(2026, 3, 10, 9, 15));

        TicketPurChaseLog log = TicketPurChaseLog.builder()
                .order(order).unitPrice(12_000L).ticketType(TicketType.NORMAL).count(1L).build();
        log.updateCount(0L); // 취소 확정 시 재고 복원을 위해 0으로 리셋된 상태(originalCount는 그대로 1)

        TicketListItem item = mapper.toTicketListItem(order, log, "7-1", 12_000L, "2", null);

        assertThat(item.getNtssOrCancl()).isEqualTo("2");
        assertThat(item.getNtssDt()).isEqualTo("2026-03-10 09:15:00"); // cancelAt
        assertThat(item.getNtssAmountSm()).isEqualTo(12_000L); // 운영정책상 예매금액과 동일
        assertThat(item.getNtssNmrsSm()).isEqualTo(1L);
        assertThat(item.getSexdstn()).isEqualTo("2");
        assertThat(item.getAge()).isEqualTo("2000");
    }

    @Test
    @DisplayName("장르·크루 등 이 앱에 데이터가 없는 필드는 운영정책이 정한 기본값/안내문구로 채워진다")
    void toTicketListItem_missingDomainData_usesPolicyDefaults() {
        Member member = member(Gender.NONE, null);
        Performance performance = performance();
        Order order = order(member, performance, TicketOrderStatus.SUCCESS);
        ReflectionTestUtils.setField(order, "orderId", 1L);
        ReflectionTestUtils.setField(order, "paidAt", LocalDateTime.of(2026, 3, 10, 0, 0));

        TicketPurChaseLog log = TicketPurChaseLog.builder()
                .order(order).unitPrice(0L).ticketType(TicketType.NORMAL).count(1L).build();

        TicketListItem item = mapper.toTicketListItem(order, log, "1-1", 0L, "1", null);

        assertThat(item.getMt10Id()).isNotEmpty();
        assertThat(item.getMt13Id()).isEqualTo(item.getMt10Id());
        assertThat(item.getGenreNm()).isEqualTo("기타"); // 등록된 장르 없음
        assertThat(item.getSeatNo()).isEmpty(); // 좌석 지정 판매 없음
        assertThat(item.getChilPrf()).isEqualTo("N");
        assertThat(item.getSexdstn()).isEqualTo("0");
        assertThat(item.getAge()).isEqualTo("0000");
        assertThat(item.getPrfCast()).isEqualTo("출연진 없음");
        assertThat(item.getPrfCrew()).isEqualTo("제작진 없음");
        assertThat(item.getEntrpsNm()).isEqualTo("기획제작사 없음");
    }

    @Test
    @DisplayName("공연 시작일/종료일이 없으면 prfPdFrom은 등록일, prfPdTo는 99991231로 채운다(운영정책 A-16/A-17)")
    void toTicketListItem_missingPerformancePeriod_usesPolicySentinels() {
        Performance performance = performance(); // start_date/end_date 둘 다 null(오픈런 등)
        ReflectionTestUtils.setField(performance, "createDate", LocalDateTime.of(2026, 2, 15, 11, 0));
        Order order = order(member(Gender.MALE, 1990), performance, TicketOrderStatus.SUCCESS);
        ReflectionTestUtils.setField(order, "orderId", 3L);
        ReflectionTestUtils.setField(order, "paidAt", LocalDateTime.of(2026, 3, 10, 12, 0));

        TicketPurChaseLog log = TicketPurChaseLog.builder()
                .order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(1L).build();

        TicketListItem item = mapper.toTicketListItem(order, log, "3-1", 10_000L, "1", null);

        assertThat(item.getPrfPdFrom()).isEqualTo("20260215");
        assertThat(item.getPrfPdTo()).isEqualTo("99991231");
    }

    @Test
    @DisplayName("공연 시작일/종료일이 있으면 그대로 YYYYMMDD로 보낸다")
    void toTicketListItem_withPerformancePeriod_formatsDates() {
        Performance performance = performance();
        ReflectionTestUtils.setField(performance, "start_date", LocalDateTime.of(2026, 3, 1, 0, 0));
        ReflectionTestUtils.setField(performance, "end_date", LocalDateTime.of(2026, 5, 31, 0, 0));
        ReflectionTestUtils.setField(performance, "createDate", LocalDateTime.of(2026, 2, 15, 11, 0));
        Order order = order(member(Gender.MALE, 1990), performance, TicketOrderStatus.SUCCESS);
        ReflectionTestUtils.setField(order, "orderId", 4L);
        ReflectionTestUtils.setField(order, "paidAt", LocalDateTime.of(2026, 3, 10, 12, 0));

        TicketPurChaseLog log = TicketPurChaseLog.builder()
                .order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(1L).build();

        TicketListItem item = mapper.toTicketListItem(order, log, "4-1", 10_000L, "1", null);

        assertThat(item.getPrfPdFrom()).isEqualTo("20260301");
        assertThat(item.getPrfPdTo()).isEqualTo("20260531");
    }

    @Test
    @DisplayName("prfAge는 '15세 이상' 텍스트로, 0/null은 '전체'로 보낸다")
    void toTicketListItem_prfAge_isPolicyText() {
        Performance limited = performance();
        ReflectionTestUtils.setField(limited, "ageLimit", 15);
        Performance unlimited = performance();
        ReflectionTestUtils.setField(unlimited, "ageLimit", 0);

        assertThat(mapOnce(limited, null).getPrfAge()).isEqualTo("15세 이상");
        assertThat(mapOnce(unlimited, null).getPrfAge()).isEqualTo("전체");
        assertThat(mapOnce(performance(), null).getPrfAge()).isEqualTo("전체"); // ageLimit null
    }

    @Test
    @DisplayName("genreNm은 KOPIS 대분류 근사값, genreNmDetail은 이 앱의 대표 장르명을 보낸다")
    void toTicketListItem_genreNmDetail_isAppGenreName() {
        Performance performance = performance();
        performance.updateGenres(List.of(GenreEntity.of(GenreType.CHILDREN_FAMILY), GenreEntity.of(GenreType.MUSICAL)));

        TicketListItem item = mapOnce(performance, null);

        assertThat(item.getGenreNm()).isEqualTo("연극");
        assertThat(item.getGenreNmDetail()).isEqualTo("아동가족극"); // 첫 번째 장르 1개만
    }

    @Test
    @DisplayName("ntssMthdCode는 주문의 예매 경로를 따르고, 경로가 없는 과거 주문은 99(기타)로 보낸다")
    void toTicketListItem_ntssMthdCode_followsReservationChannel() {
        TicketListItem mobile = mapOnce(performance(), ReservationChannel.MOBILE);
        TicketListItem web = mapOnce(performance(), ReservationChannel.WEB);
        TicketListItem legacy = mapOnce(performance(), null);

        assertThat(mobile.getNtssMthdCode()).isEqualTo("02");
        assertThat(mobile.getNtssMthdNm()).isEqualTo("모바일");
        assertThat(web.getNtssMthdCode()).isEqualTo("01");
        assertThat(legacy.getNtssMthdCode()).isEqualTo("99");
        assertThat(legacy.getNtssMthdNm()).isEqualTo("기타");
    }

    @Test
    @DisplayName("극작가/단독판매/수상실적은 창작자 입력값을 보내고, 비어 있으면 기본값을 보낸다. 내한공연은 항상 N")
    void toTicketListItem_kopisSendInfo_usesInputOrDefault() {
        Performance filled = performance();
        filled.updateKopisSendInfo(true, "빅토르 위고", true, "제5회 한국뮤지컬어워즈 작품상");
        Performance empty = performance();
        empty.updateKopisSendInfo(true, "  ", null, null);

        TicketListItem filledItem = mapOnce(filled, null);
        TicketListItem emptyItem = mapOnce(empty, null);

        assertThat(filledItem.getPrfOriginator()).isEqualTo("빅토르 위고");
        assertThat(filledItem.getSingleSale()).isEqualTo("Y");
        assertThat(filledItem.getAwards()).isEqualTo("제5회 한국뮤지컬어워즈 작품상");
        assertThat(filledItem.getVisitPrf()).isEqualTo("N");
        assertThat(emptyItem.getPrfOriginator()).isEqualTo("극작가 없음");
        assertThat(emptyItem.getSingleSale()).isEqualTo("N");
        assertThat(emptyItem.getAwards()).isEqualTo("수상실적 없음");
        assertThat(emptyItem.getVisitPrf()).isEqualTo("N");
    }

    @Test
    @DisplayName("seatReservat은 넘겨받은 좌석 수를 그대로 보내고, 좌석 수가 없으면 0으로 보낸다")
    void toTicketListItem_seatReservat_usesGivenSeatCount() {
        Order order = order(member(Gender.MALE, 1990), performance(), TicketOrderStatus.SUCCESS);
        ReflectionTestUtils.setField(order, "orderId", 5L);
        ReflectionTestUtils.setField(order, "paidAt", LocalDateTime.of(2026, 3, 10, 12, 0));
        TicketPurChaseLog log = TicketPurChaseLog.builder()
                .order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(1L).build();

        assertThat(mapper.toTicketListItem(order, log, "5-1", 10_000L, "1", 150L).getSeatReservat()).isEqualTo("150");
        assertThat(mapper.toTicketListItem(order, log, "5-1", 10_000L, "1", null).getSeatReservat()).isEqualTo("0");
    }

    @Test
    @DisplayName("할인명은 티켓이 속한 구매 로그의 것만 쓰고, 로그에 할인명이 없으면 미적용으로 보낸다")
    void toTicketListItem_discountName_fromPurchaseLogOnly() {
        Order order = order(member(Gender.MALE, 1990), performance(), TicketOrderStatus.SUCCESS);
        ReflectionTestUtils.setField(order, "orderId", 11L);
        ReflectionTestUtils.setField(order, "paidAt", LocalDateTime.of(2026, 3, 10, 12, 0));
        TicketPurChaseLog student = TicketPurChaseLog.builder()
                .order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(1L).build();
        student.recordDiscount(Discount.builder()
                .discountName("학생").discountType(DiscountType.PERCENT).discountValue("10").build(), 1_000L);
        TicketPurChaseLog early = TicketPurChaseLog.builder()
                .order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(1L).build();
        early.recordDiscount(Discount.builder()
                .discountName("조기 예매").discountType(DiscountType.FIXED).discountValue("3000").build(), 3_000L);
        TicketPurChaseLog unrecorded = TicketPurChaseLog.builder()
                .order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(1L).build();

        assertThat(mapper.toTicketListItem(order, student, "11-1", 9_000L, "1", null).getDscntKndNm()).isEqualTo("학생");
        assertThat(mapper.toTicketListItem(order, early, "11-2", 7_000L, "1", null).getDscntKndNm()).isEqualTo("조기 예매");
        assertThat(mapper.toTicketListItem(order, unrecorded, "11-3", 9_000L, "1", null).getDscntKndNm()).isEqualTo("미적용");
    }

    private TicketListItem mapOnce(Performance performance, ReservationChannel channel) {
        Order order = order(member(Gender.MALE, 1990), performance, TicketOrderStatus.SUCCESS);
        ReflectionTestUtils.setField(order, "orderId", 9L);
        ReflectionTestUtils.setField(order, "paidAt", LocalDateTime.of(2026, 3, 10, 12, 0));
        order.recordReservationChannel(channel);
        TicketPurChaseLog log = TicketPurChaseLog.builder()
                .order(order).unitPrice(10_000L).ticketType(TicketType.NORMAL).count(1L).build();
        return mapper.toTicketListItem(order, log, "9-1", 10_000L, "1", null);
    }

    private Member member(Gender gender, Integer year) {
        return Member.builder()
                .email("buyer@test.com")
                .nickName("테스터")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .gender(gender)
                .year(year)
                .build();
    }

    private Performance performance() {
        return Performance.builder()
                .kopisId("KOPIS-1")
                .title("테스트 공연")
                .venue_name("테스트 공연장")
                .area("서울특별시")
                .runTime("90분")
                .build();
    }

    private Order order(Member member, Performance performance, TicketOrderStatus status) {
        return Order.builder()
                .member(member)
                .paymentKey("pk-1")
                .performance(performance)
                .ticketOrderStatus(status)
                .build();
    }
}
