package com.yeogong.demo.performance.dto.request;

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

import java.time.LocalTime;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

// 요일 bitmask 검증 규칙(1~127)을 따로 테스트한다.
@DisplayName("EnableDatePreviewScheduleRequest — dayMask 범위(1~127) 검증")
class EnableDatePreviewScheduleRequestTest {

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

    private static EnableDatePreviewScheduleRequest of(Integer dayMask) {
        EnableDatePreviewScheduleRequest request = new EnableDatePreviewScheduleRequest();
        ReflectionTestUtils.setField(request, "dayMask", dayMask);
        ReflectionTestUtils.setField(request, "time", LocalTime.of(19, 30));
        return request;
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 10, 64, 127})
    @DisplayName("1~127 사이의 dayMask는 위반이 없다")
    void validDayMask_hasNoViolation(int dayMask) {
        Set<ConstraintViolation<EnableDatePreviewScheduleRequest>> violations = validator.validate(of(dayMask));

        assertThat(violations).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 128, 255})
    @DisplayName("0 이하이거나 127을 초과하는 dayMask는 위반이다")
    void outOfRangeDayMask_hasViolation(int dayMask) {
        Set<ConstraintViolation<EnableDatePreviewScheduleRequest>> violations = validator.validate(of(dayMask));

        assertThat(violations).isNotEmpty();
    }

    @Test
    @DisplayName("dayMask가 null이면 위반이다")
    void nullDayMask_hasViolation() {
        Set<ConstraintViolation<EnableDatePreviewScheduleRequest>> violations = validator.validate(of(null));

        assertThat(violations).isNotEmpty();
    }
}
