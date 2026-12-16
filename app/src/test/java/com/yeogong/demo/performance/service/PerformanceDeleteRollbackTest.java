package com.yeogong.demo.performance.service;

import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.performance.repository.PerformanceRepository;
import com.yeogong.demo.s3file.service.S3Service;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;

/**
 * deletePerformance() 트랜잭션 롤백 통합 테스트.
 *
 * - S3Service를 @MockBean으로 교체하여 bulkDeleteByCdnUrls() 실패 주입.
 * - 검증은 JdbcTemplate으로 DB를 직접 조회하여 1차 캐시의 영향을 받지 않는다.
 */
@SpringBootTest
@ActiveProfiles("test")
class PerformanceDeleteRollbackTest {

    @Autowired private PerformanceUpdateService performanceUpdateService;
    @Autowired private PerformanceRepository    performanceRepository;
    @Autowired private JdbcTemplate             jdbcTemplate;

    @MockBean private S3Service       s3Service;

    private Long performanceId;

    @BeforeEach
    void setUp() {
        Performance performance = Performance.builder()
                .title("롤백 테스트 공연")
                .venue_name("테스트 극장")
                .start_date(LocalDateTime.now().plusDays(5))
                .area(Area.SEOUL.getKoreanName())
                .isOpenRun(false)
                .ticketLinks(List.of("http://test.com"))
                .build();
        performanceId = performanceRepository.save(performance).getId();
    }

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM performance WHERE id = ?", performanceId);
    }

    // ─── 롤백 시나리오 ───

    @Test
    @DisplayName("deletePerformance: s3 삭제 중 예외 발생 시 performance 변경이 롤백된다")
    void deletePerformance_whenS3DeleteThrows_allChangesRolledBack() {
        doThrow(new RuntimeException("s3 삭제 실패"))
                .when(s3Service).bulkDeleteByCdnUrls(anyList());

        assertThatThrownBy(() -> performanceUpdateService.deletePerformance(performanceId))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("s3 삭제 실패");

        Boolean perfDeleted = jdbcTemplate.queryForObject(
                "SELECT deleted FROM performance WHERE id = ?", Boolean.class, performanceId);
        assertThat(perfDeleted).isFalse();
    }

    // ─── 정상 삭제 시나리오 ───

    @Test
    @DisplayName("deletePerformance: 정상 호출 시 performance가 soft-delete 된다")
    void deletePerformance_whenSuccess_performanceSoftDeleted() {
        performanceUpdateService.deletePerformance(performanceId);

        Boolean perfDeleted = jdbcTemplate.queryForObject(
                "SELECT deleted FROM performance WHERE id = ?", Boolean.class, performanceId);
        assertThat(perfDeleted).isTrue();
    }
}
