package com.yeogong.demo.performance.overseas.repository;

import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformanceGroup;
import com.yeogong.demo.performance.overseas.dto.OverseaPageRequest;
import com.yeogong.demo.performance.overseas.dto.OverseaPerformanceListDto;
import com.yeogong.demo.performance.service.KopisScheduler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 해외 공연 목록이 이미 끝난 공연을 빼는지 실제 로컬 Postgres로 확인한다 — 종료일(없으면 시작일)이 오늘 이전이면
 * 제외하고, 날짜가 둘 다 없는 일정 미정 공연도 제외한다. 다른 데이터와 섞이지 않게 고유 키워드로만 조회한다.
 */
@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class})
@ActiveProfiles("test")
@Transactional
class OverseaEndedPerformanceFilterTest {

    @MockBean private KopisScheduler kopisScheduler;

    @Autowired private OverseaPerformanceGroupRepository overseaPerformanceGroupRepository;
    @Autowired private OverseaAdvanceRepository overseaAdvanceRepository;

    private final String keyword = "endedfilter" + UUID.randomUUID().toString().substring(0, 8);
    private final LocalDate today = LocalDate.now();

    private void save(String suffix, LocalDate startDate, LocalDate endDate) {
        overseaPerformanceGroupRepository.save(OverseaPerformanceGroup.builder()
                .groupKey("E:tm-" + keyword + "-" + suffix)
                .ticketmasterId("tm-" + keyword + "-" + suffix)
                .name(keyword + " " + suffix)
                .genreId("genre")
                .url("https://example.com")
                .imageUrl("https://example.com/img.png")
                .startDate(startDate)
                .endDate(endDate)
                .eventCount(1)
                .build());
    }

    private List<String> names() {
        OverseaPageRequest request = new OverseaPageRequest();
        request.setKeyword(keyword);
        return overseaAdvanceRepository.getPerformances(request, null).getPerformances().stream()
                .map(OverseaPerformanceListDto::getName)
                .toList();
    }

    @Test
    void excludesEndedAndUndatedPerformances() {
        save("pastSingle", today.minusDays(1), null);          // 지난 단일 날짜 → 제외
        save("pastRange", today.minusDays(10), today.minusDays(1)); // 어제 끝남 → 제외
        save("todaySingle", today, null);                       // 오늘 공연 → 노출
        save("ongoing", today.minusDays(10), today.plusDays(3)); // 진행 중 → 노출
        save("future", today.plusDays(5), null);                // 예정 → 노출
        save("undated", null, null);                            // 날짜 미정 → 제외

        assertThat(names()).containsExactlyInAnyOrder(
                keyword + " todaySingle",
                keyword + " ongoing",
                keyword + " future");
    }
}
