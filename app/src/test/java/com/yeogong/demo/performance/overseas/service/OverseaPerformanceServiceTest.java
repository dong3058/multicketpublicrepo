package com.yeogong.demo.performance.overseas.service;

import com.yeogong.demo.performance.overseas.port.OverseaPerformancePort;
import com.yeogong.demo.performance.overseas.domain.CountryTag;
import com.yeogong.demo.performance.overseas.dto.OverseaPageRequest;
import com.yeogong.demo.performance.overseas.dto.OverseaPerformanceListDto;
import com.yeogong.demo.performance.overseas.dto.OverseaResponseDto;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class OverseaPerformanceServiceTest {

    @Mock private OverseaPerformancePort overseaPerformancePort;

    @InjectMocks private OverseaPerformanceService overseaPerformanceService;

    // ─────────────────────────────────────────────────────────────
    // 헬퍼
    // ─────────────────────────────────────────────────────────────

    private OverseaPageRequest buildRequest(Long cursorId, CountryTag countryTag,
                                             LocalDateTime startDate, LocalDateTime endDate) {
        OverseaPageRequest req = new OverseaPageRequest();
        ReflectionTestUtils.setField(req, "cursorId", cursorId);
        if (countryTag != null)  ReflectionTestUtils.setField(req, "countryTag", countryTag);
        if (startDate != null)   ReflectionTestUtils.setField(req, "startDate", startDate);
        if (endDate != null)     ReflectionTestUtils.setField(req, "endDate", endDate);
        return req;
    }

    // ─────────────────────────────────────────────────────────────
    // getPerformances
    // ─────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("getPerformances — repository 위임")
    class GetPerformances {

        @Test
        @DisplayName("요청을 그대로 repository에 위임하고 결과를 반환한다")
        void firstPage_delegatesToRepository() {
            OverseaPageRequest req = buildRequest(0L, null, null, null);
            OverseaResponseDto expected = new OverseaResponseDto(List.of(), false);
            when(overseaPerformancePort.getPerformances(req, null)).thenReturn(expected);

            OverseaResponseDto result = overseaPerformanceService.getPerformances(req, null);

            assertThat(result).isSameAs(expected);
            verify(overseaPerformancePort).getPerformances(req, null);
        }

        @Test
        @DisplayName("countryTag 필터가 포함된 요청도 그대로 repository에 위임한다")
        void withCountryTag_delegatesToRepository() {
            OverseaPageRequest req = buildRequest(0L, CountryTag.US, null, null);
            OverseaResponseDto expected = new OverseaResponseDto(List.of(), false);
            when(overseaPerformancePort.getPerformances(req, null)).thenReturn(expected);

            OverseaResponseDto result = overseaPerformanceService.getPerformances(req, null);

            assertThat(result).isSameAs(expected);
            verify(overseaPerformancePort).getPerformances(req, null);
        }

        @Test
        @DisplayName("날짜 필터가 포함된 요청도 그대로 repository에 위임한다")
        void withDateFilter_delegatesToRepository() {
            LocalDateTime start = LocalDateTime.of(2025, 1, 1, 0, 0, 0);
            LocalDateTime end   = LocalDateTime.of(2025, 12, 31, 23, 59, 59);
            OverseaPageRequest req = buildRequest(5L, null, start, end);
            OverseaResponseDto expected = new OverseaResponseDto(List.of(), false);
            when(overseaPerformancePort.getPerformances(req, null)).thenReturn(expected);

            OverseaResponseDto result = overseaPerformanceService.getPerformances(req, null);

            assertThat(result).isSameAs(expected);
            verify(overseaPerformancePort).getPerformances(req, null);
        }

        @Test
        @DisplayName("repository가 반환한 OverseaResponseDto를 그대로 반환한다")
        void returnsRepositoryResult_asIs() {
            OverseaPerformanceListDto item = OverseaPerformanceListDto.builder()
                    .id(1L).ticketmasterId("TM-1").name("Radiohead").city("New York")
                    .country("United States Of America").genreId("KnvZfZ7v7l1")
                    .imageUrl("https://img.example.com/1.jpg").build();
            OverseaResponseDto expected = new OverseaResponseDto(List.of(item), true);
            when(overseaPerformancePort.getPerformances(any(), any())).thenReturn(expected);

            OverseaResponseDto result = overseaPerformanceService.getPerformances(
                    buildRequest(0L, null, null, null), null);

            assertThat(result.getPerformances()).hasSize(1);
            assertThat(result.getHasNext()).isTrue();
        }

        @Test
        @DisplayName("repository는 정확히 1회 호출된다")
        void repository_isCalledOnce() {
            when(overseaPerformancePort.getPerformances(any(), any()))
                    .thenReturn(new OverseaResponseDto(List.of(), false));

            overseaPerformanceService.getPerformances(buildRequest(0L, null, null, null), null);

            verify(overseaPerformancePort, times(1)).getPerformances(any(), any());
        }
    }

    // autoComplete는 국내/해외 통합으로 PerformanceService.autoComplete()로 옮겨갔다 — 관련 테스트는 PerformanceServiceTest 참고.
    // getDetail(해외 공연 상세 조회)은 상세 화면 자체가 없어지며 삭제됨(task.md 5-1) — 관련 테스트도 함께 삭제.
}
