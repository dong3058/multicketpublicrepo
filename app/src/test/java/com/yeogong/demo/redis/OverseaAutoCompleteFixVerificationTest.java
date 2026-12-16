package com.yeogong.demo.redis;

import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.performance.dto.AutoCompleteData;
import com.yeogong.demo.performance.repository.AutoCompleteDocument;
import com.yeogong.demo.performance.dto.reponse.AutoCompleteResponse;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.repository.AutoCompleteRedisRepo;
import com.yeogong.demo.performance.service.KopisScheduler;
import com.yeogong.demo.performance.service.PerformanceService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * 2026-10-19 해외 공연 검색 버그 수정 검증용 — 실제 로컬 Redis(RediSearch)에 연결해
 * {@code PerformanceService.autoComplete()} 전체 경로(정규화 로직 포함)로 돌려본다.
 *
 * <p>검증 대상:
 * <ol>
 *   <li>영문 다중 단어 공연명/장소명(특수문자 포함)이 검색된다 — 예전엔 공백 제거 정규화가 전부
 *       지워서 "Mamma Mia! The Musical!"/"Teatro at Montecasino" 같은 검색어가 매칭되지 않았다.</li>
 *   <li>한글 띄어쓰기 불일치가 양방향으로 모두 커버된다 — 검색은 저장값과 검색어를 똑같이 정규화한
 *       titleNoSpace/venueNoSpace로만 하므로 어느 쪽에 공백이 있었든 매칭된다.</li>
 * </ol>
 */
@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class})
@ActiveProfiles("test")
class OverseaAutoCompleteFixVerificationTest {

    @MockBean private KopisScheduler kopisScheduler;
    @MockBean private AdvancePerformanceRepository advancePerformanceRepository;
    @MockBean private OverseaAdvanceRepository overseaAdvanceRepository;

    @Autowired private AutoCompleteRedisRepo autoCompleteRedisRepo;
    @Autowired private PerformanceService performanceService;

    @BeforeEach
    void setUp() {
        autoCompleteRedisRepo.deleteAll();
        when(advancePerformanceRepository.findAllForAutoComplete()).thenReturn(List.of());
        when(overseaAdvanceRepository.findAllForAutoComplete()).thenReturn(List.of());
    }

    private void saveAndWaitForIndex(AutoCompleteData... data) throws InterruptedException {
        autoCompleteRedisRepo.saveAll(java.util.Arrays.stream(data).map(AutoCompleteDocument::from).toList());
        Thread.sleep(1000);
    }

    @Test
    @DisplayName("영문 다중 단어 공연명(Mamma Mia! The Musical!) 부분 검색이 된다")
    void english_multiWordTitleWithPunctuation_searchable() throws InterruptedException {
        saveAndWaitForIndex(new AutoCompleteData("1", "Mamma Mia! The Musical!", "", PerformanceType.OVERSEA));

        List<AutoCompleteResponse> result = performanceService.autoComplete("mamma mia", null);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getTitle()).isEqualTo("Mamma Mia! The Musical!");
    }

    @Test
    @DisplayName("영문 다중 단어 장소명(Teatro at Montecasino) 부분 검색이 된다")
    void english_multiWordVenue_searchable() throws InterruptedException {
        saveAndWaitForIndex(new AutoCompleteData("2", "Some Concert", "Teatro at Montecasino", PerformanceType.OVERSEA));

        List<AutoCompleteResponse> result = performanceService.autoComplete("teatro at montecasino", null);

        assertThat(result).hasSize(1);
    }

    @Test
    @DisplayName("한글: 저장은 공백없음(라이온킹), 검색은 공백있음(라이온 킹) — 매칭된다")
    void korean_storedNoSpace_queryWithSpace_matches() throws InterruptedException {
        saveAndWaitForIndex(new AutoCompleteData("3", "라이온킹", "", PerformanceType.PERFORMANCE));

        List<AutoCompleteResponse> result = performanceService.autoComplete("라이온 킹", null);

        assertThat(result).hasSize(1);
    }

    @Test
    @DisplayName("한글: 저장은 공백있음(라이온 킹), 검색은 공백없음(라이온킹) — titleNoSpace로 매칭된다")
    void korean_storedWithSpace_queryNoSpace_matches() throws InterruptedException {
        saveAndWaitForIndex(new AutoCompleteData("4", "라이온 킹", "", PerformanceType.PERFORMANCE));

        List<AutoCompleteResponse> result = performanceService.autoComplete("라이온킹", null);

        assertThat(result).hasSize(1);
    }

    @Test
    @DisplayName("예약 문자(!)가 섞여도 Syntax error 없이 결과 없음 또는 정상 매칭으로 처리된다")
    void reservedCharacter_doesNotThrowSyntaxError() throws InterruptedException {
        saveAndWaitForIndex(new AutoCompleteData("5", "Mamma Mia! The Musical!", "", PerformanceType.OVERSEA));

        List<AutoCompleteResponse> result = performanceService.autoComplete("mamma mia! the musical!", null);

        assertThat(result).hasSize(1);
    }

    @Test
    @DisplayName("영문을 띄어쓰기 없이 연속 입력해도(mammamia) 매칭되고, 응답에는 원문 제목이 내려간다")
    void english_typedWithoutSpaces_matchesAndReturnsOriginalTitle() throws InterruptedException {
        saveAndWaitForIndex(new AutoCompleteData("6", "Mamma Mia! The Musical!", "Prince of Wales Theatre", PerformanceType.OVERSEA));

        List<AutoCompleteResponse> result = performanceService.autoComplete("mammamia", null);

        assertThat(result).hasSize(1);
        assertThat(result.get(0).getTitle()).isEqualTo("Mamma Mia! The Musical!");
        assertThat(result.get(0).getVenue()).isEqualTo("Prince of Wales Theatre");
    }

    @Test
    @DisplayName("한계: 서로 떨어진 단어 조합(mamma musical)은 매칭되지 않는다 — 정규화된 원문의 연속 부분 문자열만 찾는다")
    void nonAdjacentWords_notMatched() throws InterruptedException {
        saveAndWaitForIndex(new AutoCompleteData("7", "Mamma Mia! The Musical!", "", PerformanceType.OVERSEA));

        List<AutoCompleteResponse> result = performanceService.autoComplete("mamma musical", null);

        assertThat(result).isEmpty();
    }
}
