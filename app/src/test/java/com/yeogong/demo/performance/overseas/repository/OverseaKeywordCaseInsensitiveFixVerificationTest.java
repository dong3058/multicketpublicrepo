package com.yeogong.demo.performance.overseas.repository;

import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformanceGroup;
import com.yeogong.demo.performance.overseas.dto.OverseaPageRequest;
import com.yeogong.demo.performance.overseas.dto.OverseaResponseDto;
import com.yeogong.demo.performance.service.KopisScheduler;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 2026-10-19 해외 공연 목록 keyword 필터 대소문자 버그 수정 검증용 — 실제 로컬 Postgres에 연결해
 * {@code OverseaAdvanceRepository.getPerformances()}를 돌려본다. 고치기 전에는 QueryDSL
 * {@code .contains()}(대소문자 구분 LIKE)를 써서 저장된 원문과 대소문자가 다르면 0건이었다.
 */
@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class})
@ActiveProfiles("test")
@Transactional // 테스트 데이터가 다른 테스트/다음 실행에 남지 않도록 롤백
class OverseaKeywordCaseInsensitiveFixVerificationTest {

    @MockBean private KopisScheduler kopisScheduler;

    @Autowired private OverseaPerformanceGroupRepository overseaPerformanceGroupRepository;
    @Autowired private OverseaAdvanceRepository overseaAdvanceRepository;

    @Test
    void uppercaseKeyword_matchesMixedCaseStoredName() {
        overseaPerformanceGroupRepository.save(OverseaPerformanceGroup.builder()
                .groupKey("E:tm-mamma-mia-1")
                .ticketmasterId("tm-mamma-mia-1")
                .name("Mamma Mia! The Musical!")
                .url("https://example.com")
                .startDate(LocalDate.now().plusDays(10))
                .eventCount(1)
                .build());

        OverseaPageRequest request = new OverseaPageRequest();
        request.setKeyword("MAMMA MIA! THE MUSICAL!"); // 저장된 원문과 대소문자가 다른 검색어

        OverseaResponseDto result = overseaAdvanceRepository.getPerformances(request, null);

        assertThat(result.getPerformances())
                .extracting(dto -> dto.getName())
                .contains("Mamma Mia! The Musical!");
    }

    @Test
    void lowercaseKeyword_matchesMixedCaseStoredCity() {
        overseaPerformanceGroupRepository.save(OverseaPerformanceGroup.builder()
                .groupKey("E:tm-teatro-1")
                .ticketmasterId("tm-teatro-1")
                .name("Some Concert")
                .url("https://example.com")
                .city("Teatro at Montecasino")
                .startDate(LocalDate.now().plusDays(10))
                .eventCount(1)
                .build());

        OverseaPageRequest request = new OverseaPageRequest();
        request.setKeyword("montecasino"); // 소문자, 저장된 원문은 대문자 혼합

        OverseaResponseDto result = overseaAdvanceRepository.getPerformances(request, null);

        assertThat(result.getPerformances())
                .extracting(dto -> dto.getName())
                .contains("Some Concert");
    }
}
