package com.yeogong.demo.ticket.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link Discount#validateName(String)} — task.md 6-1, 할인명은 UTF-8 기준 50바이트 제한이다.
 * VARCHAR(n) 컬럼 길이는 문자 수 기준이라 한글(1자=3바이트) 제한을 표현할 수 없어 애플리케이션에서
 * 바이트 길이를 직접 검증한다.
 */
class DiscountTest {

    @Test
    @DisplayName("null이면 예외")
    void validateName_null_throws() {
        assertThatThrownBy(() -> Discount.validateName(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("비어있을 수 없습니다");
    }

    @Test
    @DisplayName("공백만 있으면 예외")
    void validateName_blank_throws() {
        assertThatThrownBy(() -> Discount.validateName("   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("비어있을 수 없습니다");
    }

    @Test
    @DisplayName("한글 16자(48바이트) → 정상")
    void validateName_koreanWithinLimit_ok() {
        assertThatCode(() -> Discount.validateName("가".repeat(16)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("한글 17자(51바이트) → 예외 — 문자 수가 아니라 바이트 수 기준")
    void validateName_koreanExceedsLimit_throws() {
        assertThatThrownBy(() -> Discount.validateName("가".repeat(17)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("50바이트");
    }

    @Test
    @DisplayName("영문 50자(50바이트) → 경계값 정상")
    void validateName_asciiAtBoundary_ok() {
        assertThatCode(() -> Discount.validateName("a".repeat(50)))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("영문 51자(51바이트) → 예외")
    void validateName_asciiExceedsBoundary_throws() {
        assertThatThrownBy(() -> Discount.validateName("a".repeat(51)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("50바이트");
    }

    @Test
    @DisplayName("MAX_COUNT는 9개 (4→5(task.md 3번)에 이어 9로 상향)")
    void maxCount_is9() {
        org.assertj.core.api.Assertions.assertThat(Discount.MAX_COUNT).isEqualTo(9);
    }
}
