package com.yeogong.demo.redis;

import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.performance.dto.AutoCompleteData;
import com.yeogong.demo.performance.repository.AutoCompleteDocument;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.repository.AutoCompleteRedisRepo;
import com.yeogong.demo.performance.service.KopisScheduler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static com.yeogong.demo.performance.dto.AutoCompleteData.normalizeForSearch;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * 실제 Redis(localhost:6379, RediSearch 모듈 포함) 연결 기반 통합 테스트.
 *
 * <p>RediSearch 기본 TEXT 토크나이저는 공백뿐 아니라 {@code ,.<>{}[]"':;!@#$%^&*()-+=~} 같은
 * 특수문자도 단어 구분자로 취급한다. 그래서 검색 필드(titleNoSpace/venueNoSpace)에는
 * {@link AutoCompleteData#normalizeForSearch}로 구분자와 공백을 다 지운 값을 저장하고, 검색어도 같은
 * 함수로 정규화한다 — 문서마다 단일 토큰이 되어 {@code containing()}이 원문 전체에 대한 부분일치가 된다.
 * 이 테스트는 한글·영문·숫자가 섞인 값에 특수문자가 끼어 있을 때:
 * <ol>
 *   <li>특수문자로 끊긴 양쪽 단어가 각각 검색되는지</li>
 *   <li>단어 앞뒤를 특수문자로 감싸도 단어 자체로 검색되는지</li>
 *   <li>특수문자를 가로지르는 부분 문자열도 정규화 후 검색되는지(예전 토큰 단위 검색에선 안 됐음)</li>
 * </ol>
 * 를 검증한다.
 */
@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class})
@ActiveProfiles("test")
class AutoCompleteRedisTokenizationTest {

    @MockBean private KopisScheduler kopisScheduler;
    @MockBean private AdvancePerformanceRepository advancePerformanceRepository;
    @MockBean private OverseaAdvanceRepository overseaAdvanceRepository;

    @Autowired private AutoCompleteRedisRepo autoCompleteRedisRepo;

    @BeforeEach
    void setUp() {
        autoCompleteRedisRepo.deleteAll();
        when(advancePerformanceRepository.findAllForAutoComplete()).thenReturn(List.of());
        when(overseaAdvanceRepository.findAllForAutoComplete()).thenReturn(List.of());
    }

    private void saveAndWaitForIndex(AutoCompleteData... data) throws InterruptedException {
        autoCompleteRedisRepo.saveAll(java.util.Arrays.stream(data).map(AutoCompleteDocument::from).toList());
        Thread.sleep(1000); // RediSearch 색인 반영까지 약간의 지연이 있다(기존 통합 테스트와 동일한 관례)
    }

    // ─────────────────────────────────────────────────────────────
    // 특수문자로 단어 중간이 끊겨도 → 양쪽 단어가 각각 검색된다
    // ─────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("특수문자로 단어 중간이 끊겨도 양쪽 단어가 각각 검색된다")
    class WordSplitBySpecialCharacter {

        @Test
        @DisplayName("한글: '레미-제라블' → '레미'와 '제라블' 각각으로 검색된다")
        void korean_hyphenSplit_bothHalvesSearchable() throws InterruptedException {
            saveAndWaitForIndex(new AutoCompleteData("1", "레미-제라블", "예술의 전당", PerformanceType.PERFORMANCE));

            assertThat(autoCompleteRedisRepo.findByTitleTextSearch("레미")).hasSize(1);
            assertThat(autoCompleteRedisRepo.findByTitleTextSearch("제라블")).hasSize(1);
        }

        @Test
        @DisplayName("영문: 'Cats-Dogs' → 'Cats'와 'Dogs' 각각으로 검색된다")
        void english_hyphenSplit_bothHalvesSearchable() throws InterruptedException {
            saveAndWaitForIndex(new AutoCompleteData("1", "Cats-Dogs", "New York", PerformanceType.OVERSEA));

            assertThat(autoCompleteRedisRepo.findByTitleTextSearch("Cats")).hasSize(1);
            assertThat(autoCompleteRedisRepo.findByTitleTextSearch("Dogs")).hasSize(1);
        }

        @Test
        @DisplayName("숫자 혼합: '공연#2024' → '공연'과 '2024' 각각으로 검색된다")
        void numeric_hashSplit_bothHalvesSearchable() throws InterruptedException {
            saveAndWaitForIndex(new AutoCompleteData("1", "공연#2024", "제2공연장", PerformanceType.PERFORMANCE));

            assertThat(autoCompleteRedisRepo.findByTitleTextSearch("공연")).hasSize(1);
            assertThat(autoCompleteRedisRepo.findByTitleTextSearch("2024")).hasSize(1);
        }

        @Test
        @DisplayName("venue_name도 동일 — '블루-스퀘어' → '블루'와 '스퀘어' 각각으로 검색된다")
        void venue_hyphenSplit_bothHalvesSearchable() throws InterruptedException {
            saveAndWaitForIndex(new AutoCompleteData("1", "캣츠", "블루-스퀘어", PerformanceType.PERFORMANCE));

            assertThat(autoCompleteRedisRepo.findByVenueTextSearch("블루")).hasSize(1);
            assertThat(autoCompleteRedisRepo.findByVenueTextSearch("스퀘어")).hasSize(1);
        }
    }

    // ─────────────────────────────────────────────────────────────
    // 단어 앞뒤를 특수문자로 감싸도, 단어 자체로 검색된다
    // ─────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("단어 앞뒤를 특수문자로 감싸도 그 단어 자체로 검색된다")
    class WordWrappedBySpecialCharacter {

        @Test
        @DisplayName("한글: '!레미제라블!' → 특수문자 없이 '레미제라블'로 검색된다")
        void korean_wrappedWithExclamation_stillSearchableByBareWord() throws InterruptedException {
            saveAndWaitForIndex(new AutoCompleteData("1", "!레미제라블!", "예술의 전당", PerformanceType.PERFORMANCE));

            assertThat(autoCompleteRedisRepo.findByTitleTextSearch("레미제라블")).hasSize(1);
        }

        @Test
        @DisplayName("영문: '(Cats)' → 괄호 없이 'Cats'로 검색된다")
        void english_wrappedWithParentheses_stillSearchableByBareWord() throws InterruptedException {
            saveAndWaitForIndex(new AutoCompleteData("1", "(Cats)", "New York", PerformanceType.OVERSEA));

            assertThat(autoCompleteRedisRepo.findByTitleTextSearch("Cats")).hasSize(1);
        }

        @Test
        @DisplayName("숫자: '[2024]' → 대괄호 없이 '2024'로 검색된다")
        void numeric_wrappedWithBrackets_stillSearchableByBareWord() throws InterruptedException {
            saveAndWaitForIndex(new AutoCompleteData("1", "공연", "[2024]홀", PerformanceType.PERFORMANCE));

            assertThat(autoCompleteRedisRepo.findByVenueTextSearch("2024")).hasSize(1);
        }
    }

    // ─────────────────────────────────────────────────────────────
    // 특수문자를 가로지르는 부분 문자열도 정규화하면 검색된다
    // (예전 title 필드의 토큰 단위 검색에서는 안 되던 것)
    // ─────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("특수문자를 가로지르는 부분 문자열도 정규화하면 검색된다")
    class SubstringAcrossSeparatorSearchable {

        @Test
        @DisplayName("'레미-제라블'을 '미-제'(정규화 → '미제')로 검색할 수 있다")
        void korean_substringAcrossHyphen_found() throws InterruptedException {
            saveAndWaitForIndex(new AutoCompleteData("1", "레미-제라블", "예술의 전당", PerformanceType.PERFORMANCE));

            assertThat(autoCompleteRedisRepo.findByTitleTextSearch(normalizeForSearch("미-제"))).hasSize(1);
        }

        @Test
        @DisplayName("'Cats-Dogs'를 'ts-Do'(정규화 → 'tsDo')로 검색할 수 있다")
        void english_substringAcrossHyphen_found() throws InterruptedException {
            saveAndWaitForIndex(new AutoCompleteData("1", "Cats-Dogs", "New York", PerformanceType.OVERSEA));

            assertThat(autoCompleteRedisRepo.findByTitleTextSearch(normalizeForSearch("ts-Do"))).hasSize(1);
        }

        @Test
        @DisplayName("원문에 없는 문자열은 검색되지 않는다(대조군)")
        void notContained_notFound() throws InterruptedException {
            saveAndWaitForIndex(new AutoCompleteData("1", "레미-제라블", "예술의 전당", PerformanceType.PERFORMANCE));

            assertThat(autoCompleteRedisRepo.findByTitleTextSearch("라블레")).isEmpty();
        }
    }
}
