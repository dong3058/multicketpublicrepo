package com.yeogong.demo.performance.dto.request;

import com.yeogong.demo.ticket.TicketType;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

// 공연 등록(v1/v2)·수정 요청의 amount·ageLimit·limitTime·ticketInfos[].price는 음수를 받지 않는다(0은 허용).
// ticketInfos는 @Valid로 원소 검증이 전파되는지까지 함께 본다.
@DisplayName("공연 등록·수정 요청 — 수량·연령·마감시간·가격 음수 거부")
class PerformanceRequestNonNegativeTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUpValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidatorFactory() {
        factory.close();
    }

    private static Set<String> violatedPaths(Object target) {
        return validator.validate(target).stream()
                .map(ConstraintViolation::getPropertyPath)
                .map(Object::toString)
                .collect(Collectors.toSet());
    }

    private static TicketInfoRequest ticket(long price) {
        TicketInfoRequest req = new TicketInfoRequest();
        ReflectionTestUtils.setField(req, "ticketType", TicketType.NORMAL);
        ReflectionTestUtils.setField(req, "price", price);
        return req;
    }

    @ParameterizedTest
    @ValueSource(strings = {"amount", "ageLimit", "limitTime"})
    @DisplayName("등록(v1) — 음수면 위반, 0이면 통과")
    void registerV1_negativeRejected_zeroAllowed(String field) {
        PerformanceRegisterRequest request = new PerformanceRegisterRequest();
        ReflectionTestUtils.setField(request, field, field.equals("amount") ? (Object) (-1L) : (Object) (-1));
        assertThat(violatedPaths(request)).contains(field);

        ReflectionTestUtils.setField(request, field, field.equals("amount") ? (Object) 0L : (Object) 0);
        assertThat(violatedPaths(request)).doesNotContain(field);
    }

    @ParameterizedTest
    @ValueSource(strings = {"amount", "ageLimit", "limitTime"})
    @DisplayName("등록(v2) — 음수면 위반, 0이면 통과")
    void registerV2_negativeRejected_zeroAllowed(String field) {
        PerformanceRegisterRequestV2 request = new PerformanceRegisterRequestV2();
        ReflectionTestUtils.setField(request, field, field.equals("amount") ? (Object) (-1L) : (Object) (-1));
        assertThat(violatedPaths(request)).contains(field);

        ReflectionTestUtils.setField(request, field, field.equals("amount") ? (Object) 0L : (Object) 0);
        assertThat(violatedPaths(request)).doesNotContain(field);
    }

    @ParameterizedTest
    @ValueSource(strings = {"amount", "ageLimit", "limitTime"})
    @DisplayName("수정 — 음수면 위반, 0이면 통과")
    void update_negativeRejected_zeroAllowed(String field) {
        PerformanceUpdateRequest request = new PerformanceUpdateRequest();
        ReflectionTestUtils.setField(request, field, field.equals("amount") ? (Object) (-1L) : (Object) (-1));
        assertThat(violatedPaths(request)).contains(field);

        ReflectionTestUtils.setField(request, field, field.equals("amount") ? (Object) 0L : (Object) 0);
        assertThat(violatedPaths(request)).doesNotContain(field);
    }

    @Test
    @DisplayName("ticketInfos[].price 음수는 등록·수정 요청 검증으로 전파되어 위반, 0원은 통과")
    void ticketPrice_negativeRejectedThroughCascade() {
        PerformanceRegisterRequest register = new PerformanceRegisterRequest();
        ReflectionTestUtils.setField(register, "ticketInfos", List.of(ticket(-1L)));
        assertThat(violatedPaths(register)).contains("ticketInfos[0].price");

        PerformanceUpdateRequest update = new PerformanceUpdateRequest();
        ReflectionTestUtils.setField(update, "ticketInfos", List.of(ticket(-1L)));
        assertThat(violatedPaths(update)).contains("ticketInfos[0].price");

        ReflectionTestUtils.setField(update, "ticketInfos", List.of(ticket(0L)));
        assertThat(violatedPaths(update)).doesNotContain("ticketInfos[0].price");
    }

    @Test
    @DisplayName("인당 최대 예매 수 — 등록(v1·v2)은 null이면 위반, 필드를 빼면 기본값 1로 통과")
    void maxReservation_register_nullRejected_defaultOne() {
        PerformanceRegisterRequest v1 = new PerformanceRegisterRequest();
        assertThat(violatedPaths(v1)).doesNotContain("maxReservationPerPerson");
        ReflectionTestUtils.setField(v1, "maxReservationPerPerson", null);
        assertThat(violatedPaths(v1)).contains("maxReservationPerPerson");

        PerformanceRegisterRequestV2 v2 = new PerformanceRegisterRequestV2();
        assertThat(violatedPaths(v2)).doesNotContain("maxReservationPerPerson");
        ReflectionTestUtils.setField(v2, "maxReservationPerPerson", null);
        assertThat(violatedPaths(v2)).contains("maxReservationPerPerson");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    @DisplayName("인당 최대 예매 수 — 수정은 1 미만이면 위반")
    void maxReservation_update_belowOneRejected(int value) {
        PerformanceUpdateRequest request = new PerformanceUpdateRequest();
        ReflectionTestUtils.setField(request, "maxReservationPerPerson", value);
        assertThat(violatedPaths(request)).contains("maxReservationPerPerson");
    }

    @Test
    @DisplayName("인당 최대 예매 수 — 수정은 null(기존값 유지)과 1 이상이면 통과")
    void maxReservation_update_nullOrPositiveAllowed() {
        PerformanceUpdateRequest request = new PerformanceUpdateRequest();
        assertThat(violatedPaths(request)).doesNotContain("maxReservationPerPerson");
        ReflectionTestUtils.setField(request, "maxReservationPerPerson", 1);
        assertThat(violatedPaths(request)).doesNotContain("maxReservationPerPerson");
    }
}
