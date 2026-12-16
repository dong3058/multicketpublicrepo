package com.yeogong.demo.ticket.service;

import com.yeogong.demo.ticket.port.TicketPurchaseLogPort;
import com.yeogong.demo.ticket.port.DiscountPort;
import com.yeogong.demo.payment.port.OrderStockPort;
import com.yeogong.demo.payment.entity.ReservationChannel;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.ticket.TicketType;
import com.yeogong.demo.ticket.dto.TicketPurchaseItem;
import com.yeogong.demo.ticket.dto.TicketPurchaseRequest;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.exception.TicketException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * TicketOrderTransactionService.createOrderAndDeduct() — 예매자(buyer) 정보 기록 단위 테스트
 * (task.md "예매자 정보를 요청에 담을 자리가 없습니다").
 *
 * <h3>검증 항목</h3>
 * <ul>
 *   <li>요청의 예매자 4개 필드를 그대로 Order에 기록한다(member 정보로 대체하지 않음)</li>
 *   <li>요청 DTO는 4개 필드 중 하나라도 비어 있으면 검증 위반이다</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class TicketOrderTransactionServiceBuyerInfoTest {

    @Mock private OrderStockPort orderStockPort;
    @Mock private TicketPurchaseLogPort ticketPurchaseLogPort;
    @Mock private DiscountPort discountPort;

    @InjectMocks private TicketOrderTransactionService ticketOrderTransactionService;

    private static final Long TICKET_DATE_ID = 1L;
    private static final Long PERFORMANCE_ID = 10L;

    private Performance mockPerformance;
    private TicketDate mockTicketDate;

    @BeforeEach
    void setUp() {
        mockPerformance = mock(Performance.class);
        // Mockito는 Integer 반환을 0으로 채우므로 명시적으로 null(인당 한도 없음)을 둔다 — 누적 매수 검사는 별도 테스트에서 다룬다.
        lenient().when(mockPerformance.getMaxReservationPerPerson()).thenReturn(null);
        when(mockPerformance.getId()).thenReturn(PERFORMANCE_ID);

        mockTicketDate = mock(TicketDate.class);
        when(mockTicketDate.getId()).thenReturn(TICKET_DATE_ID);

        when(orderStockPort.insertOrderDeductingStock(any(Order.class), any(), anyList(), anyLong()))
                .thenReturn(Optional.of(1L));
    }

    @Nested
    @DisplayName("예매자 정보 — 요청 값을 그대로 기록")
    class RecordsRequestBuyerInfo {

        @Test
        @DisplayName("요청의 예매자 4개 필드를 결제하는 member 정보와 무관하게 그대로 Order에 기록한다")
        void recordsRequestBuyerInfoAsIs() {
            Member payer = realMember("결제자", "payer@test.com", "01000000000", 1990, 1, 1);
            LocalDate buyerBirth = LocalDate.of(2000, 5, 5);

            ticketOrderTransactionService.createOrderAndDeduct(payer, mockTicketDate, mockPerformance,
                    Map.of(TicketType.NORMAL, 50_000L),
                    buildRequest("예매자", buyerBirth, "buyer@test.com", "01011112222"), ReservationChannel.WEB);

            // 예매자 정보는 주문을 저장하기 전에 채워진다(저장 뒤 UPDATE가 따로 나가지 않게).
            ArgumentCaptor<Order> saved = ArgumentCaptor.forClass(Order.class);
            verify(orderStockPort).insertOrderDeductingStock(saved.capture(), any(), anyList(), anyLong());
            assertThat(saved.getValue().getBuyerName()).isEqualTo("예매자");
            assertThat(saved.getValue().getBuyerBirthDate()).isEqualTo(buyerBirth);
            assertThat(saved.getValue().getBuyerEmail()).isEqualTo("buyer@test.com");
            assertThat(saved.getValue().getBuyerPhoneNumber()).isEqualTo("01011112222");
        }
    }

    @Nested
    @DisplayName("예매자 정보 필수 검증 — 요청 DTO(@Valid)")
    class RequestValidation {

        private final jakarta.validation.Validator validator =
                jakarta.validation.Validation.buildDefaultValidatorFactory().getValidator();

        @Test
        @DisplayName("4개 필드가 모두 채워지면 위반이 없다")
        void allPresent_noViolation() {
            assertThat(validator.validate(
                    buildRequest("예매자", LocalDate.of(2000, 5, 5), "buyer@test.com", "01011112222"))).isEmpty();
        }

        @Test
        @DisplayName("이메일·전화번호 형식이 틀리면 위반이다(전화번호는 하이픈 없는 숫자만)")
        void invalidFormat_violation() {
            LocalDate birth = LocalDate.of(2000, 5, 5);
            assertThat(validator.validate(buildRequest("예매자", birth, "not-an-email", "01011112222"))).hasSize(1);
            assertThat(validator.validate(buildRequest("예매자", birth, "a@b", "01011112222"))).hasSize(1);
            assertThat(validator.validate(buildRequest("예매자", birth, "b@test.com", "010-1111-2222"))).hasSize(1);
            assertThat(validator.validate(buildRequest("예매자", birth, "b@test.com", "0211112222"))).hasSize(1);
        }

        @Test
        @DisplayName("이름/생년월일/이메일/전화번호 중 하나라도 비어 있으면(null·공백) 위반이다")
        void anyMissing_violation() {
            LocalDate birth = LocalDate.of(2000, 5, 5);
            assertThat(validator.validate(buildRequest(null, birth, "b@test.com", "01011112222"))).isNotEmpty();
            assertThat(validator.validate(buildRequest("예매자", null, "b@test.com", "01011112222"))).isNotEmpty();
            assertThat(validator.validate(buildRequest("예매자", birth, "  ", "01011112222"))).isNotEmpty();
            assertThat(validator.validate(buildRequest("예매자", birth, "b@test.com", ""))).isNotEmpty();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  헬퍼
    // ════════════════════════════════════════════════════════════════════

    /** name/phoneNumber는 @Builder에 없어 ReflectionTestUtils로 직접 채운다(Member.updateVerificationInfo 전용 필드). */
    private Member realMember(String name, String email, String phone, Integer year, Integer month, Integer day) {
        Member member = Member.builder()
                .email(email)
                .year(year)
                .month(month)
                .day(day)
                .build();
        ReflectionTestUtils.setField(member, "name", name);
        ReflectionTestUtils.setField(member, "phoneNumber", phone);
        return member;
    }

    private TicketPurchaseRequest buildRequest(String buyerName,
                                               LocalDate buyerBirthDate, String buyerEmail, String buyerPhoneNumber) {
        TicketPurchaseItem item = new TicketPurchaseItem();
        ReflectionTestUtils.setField(item, "ticketType", TicketType.NORMAL);
        ReflectionTestUtils.setField(item, "count", 1L);

        TicketPurchaseRequest req = new TicketPurchaseRequest();
        ReflectionTestUtils.setField(req, "ticketDateId", TICKET_DATE_ID);
        ReflectionTestUtils.setField(req, "performanceId", PERFORMANCE_ID);
        ReflectionTestUtils.setField(req, "ticketItems", List.of(item));
        ReflectionTestUtils.setField(req, "buyerName", buyerName);
        ReflectionTestUtils.setField(req, "buyerBirthDate", buyerBirthDate);
        ReflectionTestUtils.setField(req, "buyerEmail", buyerEmail);
        ReflectionTestUtils.setField(req, "buyerPhoneNumber", buyerPhoneNumber);
        return req;
    }
}
