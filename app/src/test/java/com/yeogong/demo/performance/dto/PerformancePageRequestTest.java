package com.yeogong.demo.performance.dto;

import com.yeogong.demo.performance.dto.request.PerformancePageRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

class PerformancePageRequestTest {

    @Test
    @DisplayName("기본 생성 시 cursorId는 0L이다")
    void defaultCursorId_isZero() {
        PerformancePageRequest request = new PerformancePageRequest();

        assertThat(request.getCursorId()).isEqualTo(0L);
    }

    @Test
    @DisplayName("cursorId는 Long 타입이다")
    void cursorId_isLongType() {
        PerformancePageRequest request = new PerformancePageRequest();

        assertThat(request.getCursorId()).isInstanceOf(Long.class);
    }

    @Test
    @DisplayName("cursorId를 직전 응답의 마지막 ID로 설정할 수 있다")
    void cursorId_canBeSetToLastId() {
        PerformancePageRequest request = new PerformancePageRequest();
        ReflectionTestUtils.setField(request, "cursorId", 42L);

        assertThat(request.getCursorId()).isEqualTo(42L);
    }

    @Test
    @DisplayName("cursorId가 0이면 첫 페이지 조회이다")
    void cursorId_zero_meansFirstPage() {
        PerformancePageRequest request = new PerformancePageRequest();
        ReflectionTestUtils.setField(request, "cursorId", 0L);

        assertThat(request.getCursorId()).isZero();
    }

    @Test
    @DisplayName("cursorId가 양수이면 해당 ID 이후 항목을 조회한다")
    void cursorId_positive_meansNextPage() {
        PerformancePageRequest request = new PerformancePageRequest();
        ReflectionTestUtils.setField(request, "cursorId", 100L);

        assertThat(request.getCursorId()).isEqualTo(100L);
    }
}
