package com.yeogong.demo.payment.entity;

import com.yeogong.demo.member.domain.entity.Member;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Order.resolveBuyerName()/resolveBuyerBirthDate()/resolveBuyerEmail()/resolveBuyerPhoneNumber() —
 * buyer_name 컬럼이 생기기 전(과거)에 만들어진 주문(recordBuyerInfo 호출 이력 없음)을 결제한 member
 * 본인 정보로 대체하는 로직 단위 테스트. Order.resolveDiscountAmount()와 동일한 과거-데이터 보정 패턴.
 */
class OrderBuyerInfoResolveTest {

    @Nested
    @DisplayName("recordBuyerInfo로 예매자 정보가 기록된 주문")
    class WithRecordedBuyerInfo {

        @Test
        @DisplayName("기록된 예매자 정보를 그대로 반환한다 (결제한 member 정보와 다르더라도)")
        void returnsRecordedValueAsIs() {
            Member payer = memberWith("결제자", "payer@test.com", "010-0000-0000", 1990, 1, 1);
            Order order = orderWith(payer);
            LocalDate buyerBirth = LocalDate.of(2000, 5, 5);

            order.recordBuyerInfo("예매자", buyerBirth, "buyer@test.com", "010-1111-2222");

            assertThat(order.resolveBuyerName()).isEqualTo("예매자");
            assertThat(order.resolveBuyerBirthDate()).isEqualTo(buyerBirth);
            assertThat(order.resolveBuyerEmail()).isEqualTo("buyer@test.com");
            assertThat(order.resolveBuyerPhoneNumber()).isEqualTo("010-1111-2222");
        }
    }

    @Nested
    @DisplayName("buyer_name 컬럼이 생기기 전(과거) 주문 — recordBuyerInfo 호출 이력이 없음")
    class LegacyOrderWithoutBuyerInfo {

        @Test
        @DisplayName("결제한 member 본인의 이름/이메일/전화번호로 대체한다")
        void fallsBackToPayingMember() {
            Member payer = memberWith("결제자", "payer@test.com", "010-0000-0000", 1990, 1, 1);
            Order order = orderWith(payer);

            assertThat(order.resolveBuyerName()).isEqualTo("결제자");
            assertThat(order.resolveBuyerBirthDate()).isEqualTo(LocalDate.of(1990, 1, 1));
            assertThat(order.resolveBuyerEmail()).isEqualTo("payer@test.com");
            assertThat(order.resolveBuyerPhoneNumber()).isEqualTo("010-0000-0000");
        }

        @Test
        @DisplayName("member 생년월일 정보(year/month/day)가 없으면 resolveBuyerBirthDate는 null")
        void memberWithoutBirthInfo_resolvesNull() {
            Member payer = memberWith("결제자", "payer@test.com", "010-0000-0000", null, null, null);
            Order order = orderWith(payer);

            assertThat(order.resolveBuyerBirthDate()).isNull();
        }
    }

    private Member memberWith(String name, String email, String phone, Integer year, Integer month, Integer day) {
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

    private Order orderWith(Member member) {
        return Order.builder()
                .member(member)
                .ticketOrderStatus(TicketOrderStatus.PENDING)
                .build();
    }
}
