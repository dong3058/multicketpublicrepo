package com.yeogong.demo.ticket.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.yeogong.demo.payment.dto.OrderListDto;
import com.yeogong.demo.payment.dto.TicketInfoDtos;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.ticket.DiscountType;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 구매 요청 v1·v3와 v1 주문 조회 응답의 JSON 계약. v1은 요청이 그대로 통하고 응답에는 필드 추가만 있어야 한다.
 */
@DisplayName("티켓 구매 v1·v3 JSON 계약")
class TicketPurchaseContractTest {

    private static final String BUYER = """
            "buyerName": "홍길동", "buyerBirthDate": "1990-01-01",
            "buyerEmail": "hong@example.com", "buyerPhoneNumber": "01012345678"
            """;

    private static ValidatorFactory factory;
    private static Validator validator;
    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @BeforeAll
    static void setUpValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    private TicketPurchaseRequestV3 parseV3(String ticketItems) throws Exception {
        return objectMapper.readValue("""
                {"ticketDateId": 1, "performanceId": 10, "ticketItems": %s, %s}
                """.formatted(ticketItems, BUYER), TicketPurchaseRequestV3.class);
    }

    @Nested
    @DisplayName("요청")
    class Request {

        @Test
        @DisplayName("v1 — 주문 단위 discountId가 모든 줄에 똑같이 걸린다")
        void v1_orderDiscountAppliesToEveryLine() throws Exception {
            TicketPurchaseRequest request = objectMapper.readValue("""
                    {"ticketDateId": 1, "performanceId": 10, "discountId": 7,
                     "ticketItems": [{"ticketType": "NORMAL", "count": 2}, {"ticketType": "NORMAL", "count": 1}], %s}
                    """.formatted(BUYER), TicketPurchaseRequest.class);

            assertThat(validator.validate(request)).isEmpty();
            assertThat(request.toPurchaseLines()).containsExactly(
                    new TicketPurchaseLine("NORMAL", 2L, 7L), new TicketPurchaseLine("NORMAL", 1L, 7L));
        }

        @Test
        @DisplayName("v1 — ticketItems가 없으면 빈 줄 목록이다(구매 서비스가 거절)")
        void v1_withoutItems_emptyLines() {
            assertThat(new TicketPurchaseRequest().toPurchaseLines()).isEmpty();
        }

        @Test
        @DisplayName("v3 — 줄마다 자기 discountId를 갖고, 생략하면 할인 미적용이다")
        void v3_discountPerLine() throws Exception {
            TicketPurchaseRequestV3 request = parseV3("""
                    [{"ticketType": "NORMAL", "count": 1, "discountId": 7},
                     {"ticketType": "NORMAL", "count": 2, "discountId": 8},
                     {"ticketType": "NORMAL", "count": 1}]
                    """);

            assertThat(validator.validate(request)).isEmpty();
            assertThat(request.toPurchaseLines()).containsExactly(
                    new TicketPurchaseLine("NORMAL", 1L, 7L),
                    new TicketPurchaseLine("NORMAL", 2L, 8L),
                    new TicketPurchaseLine("NORMAL", 1L, null));
        }

        @ParameterizedTest
        @ValueSource(strings = {
                "null",
                "[]",
                "[null]",
                "[{\"ticketType\": \"NORMAL\"}]",
                "[{\"ticketType\": \"NORMAL\", \"count\": 0}]",
                "[{\"ticketType\": \" \", \"count\": 1}]"
        })
        @DisplayName("v3 — 빈 목록·null 항목·매수 0 이하·빈 티켓 종류는 입력 검증에서 걸린다")
        void v3_invalidItems_violate(String ticketItems) throws Exception {
            assertThat(validator.validate(parseV3(ticketItems)))
                    .isNotEmpty()
                    .allSatisfy(v -> assertThat(v.getPropertyPath().toString()).startsWith("ticketItems"));
        }
    }

    @Nested
    @DisplayName("v1 주문 조회 응답")
    class OrderResponse {

        @Test
        @DisplayName("티켓 항목은 기존 4개 필드의 이름·값이 그대로고 할인 필드 4개만 늘었다")
        void ticketInfo_onlyAddsFields() {
            JsonNode json = objectMapper.valueToTree(
                    new TicketInfoDtos(1L, 10_000L, "NORMAL", 2L, DiscountType.FIXED, "3000", "조기 예매", 6_000L));

            assertThat(fieldNames(json)).containsExactlyInAnyOrder("orderId", "price", "ticketType", "count",
                    "discountType", "discountValue", "discountName", "discountAmount");
            assertThat(json.get("orderId").asLong()).isEqualTo(1L);
            // 가격은 할인 전 단가 그대로다.
            assertThat(json.get("price").asLong()).isEqualTo(10_000L);
            assertThat(json.get("ticketType").isTextual()).isTrue();
            assertThat(json.get("ticketType").asText()).isEqualTo("NORMAL");
            assertThat(json.get("count").asLong()).isEqualTo(2L);
        }

        @Test
        @DisplayName("주문 단위 할인 종류·값은 여전히 노출되지 않아, 할인이 섞여 null이어도 기존 클라이언트가 보는 필드는 같다")
        void order_doesNotExposeDiscountTypeAndValue() {
            OrderListDto order = new OrderListDto(1L, "pk", null, null, TicketOrderStatus.SUCCESS,
                    null, null, 7_000L, 33_000L, 0L,
                    10L, "공연", null, "극장", "홍길동", null, null, null);
            order.addTicketInfo(new TicketInfoDtos(1L, 10_000L, "NORMAL", 1L, DiscountType.PERCENT, "10", "학생", 1_000L));
            order.addTicketInfo(new TicketInfoDtos(1L, 10_000L, "NORMAL", 2L, DiscountType.FIXED, "3000", "조기 예매", 6_000L));

            JsonNode json = objectMapper.valueToTree(order);

            assertThat(fieldNames(json)).doesNotContain("discountType", "discountValue");
            assertThat(json.get("discountName").asText()).isEqualTo("학생, 조기 예매");
            assertThat(json.get("discountAmount").asLong()).isEqualTo(7_000L);
            assertThat(json.get("finalPaymentAmount").asLong()).isEqualTo(33_000L);
        }

        private List<String> fieldNames(JsonNode json) {
            List<String> names = new ArrayList<>();
            json.fieldNames().forEachRemaining(names::add);
            return names;
        }
    }
}
