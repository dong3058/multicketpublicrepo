package com.yeogong.demo.redis;

import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.redis.service.AutoCompleteRedisService;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.performance.dto.AutoCompleteData;
import com.yeogong.demo.performance.repository.AutoCompleteDocument;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.repository.AutoCompleteRedisRepo;
import com.yeogong.demo.performance.service.KopisScheduler;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.when;

/**
 * 실제 Redis(localhost:6379) 연결 기반 통합 테스트.
 * application-test.yaml 의 Redis 설정(localhost:6379, pw:test)에 해당하는
 * Redis Stack(RediSearch 모듈 포함) 서버가 로컬에서 실행 중이어야 합니다.
 *
 * - KopisScheduler               : @PostConstruct 배치 실행을 방지하기 위해 MockBean 처리
 * - AdvancePerformanceRepository : JPA 의존 없이 Redis 동작만 검증하기 위해 MockBean 처리
 * - OverseaAdvanceRepository     : JPA 의존 없이 Redis 동작만 검증하기 위해 MockBean 처리
 */
@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class})
@ActiveProfiles("test")
class AutoCompleteRedisIntegrationTest {

    @MockBean private KopisScheduler kopisScheduler;
    @MockBean private AdvancePerformanceRepository advancePerformanceRepository;
    @MockBean private OverseaAdvanceRepository overseaAdvanceRepository;

    @Autowired private AutoCompleteRedisService autoCompleteRedisService;
    @Autowired private AutoCompleteRedisRepo autoCompleteRedisRepo;
    @Autowired private StringRedisTemplate redisTemplate;

    @BeforeEach
    void setUp() {
        autoCompleteRedisRepo.deleteAll();
        when(advancePerformanceRepository.findAllForAutoComplete()).thenReturn(List.of());
        when(overseaAdvanceRepository.findAllForAutoComplete()).thenReturn(List.of());
    }

    // ═══════════════════════════════════════════════════════════════
    // uploadAutoCompleteData
    // ═══════════════════════════════════════════════════════════════
    @Nested
    @DisplayName("uploadAutoCompleteData — 실제 Redis 연동")
    class UploadAutoCompleteData {

        @Test
        @DisplayName("공연 데이터가 Redis에 저장된다")
        void upload_storesDataInRedis() {
            when(advancePerformanceRepository.findAllForAutoComplete()).thenReturn(List.of(
                    new AutoCompleteData("1", "레미제라블", "예술의 전당", PerformanceType.PERFORMANCE),
                    new AutoCompleteData("2", "캣츠", "블루 스퀘어", PerformanceType.PERFORMANCE)
            ));

            autoCompleteRedisService.uploadAutoCompleteData();

            assertThat(autoCompleteRedisRepo.findById("1_PERFORMANCE")).isPresent();
            assertThat(autoCompleteRedisRepo.findById("2_PERFORMANCE")).isPresent();
        }

        @Test
        @DisplayName("기존 데이터가 있어도 deleteAll 후 새 데이터만 남는다")
        void upload_replacesExistingData() {
            autoCompleteRedisRepo.saveAll(List.of(
                    AutoCompleteDocument.from(new AutoCompleteData("99", "삭제될공연", "삭제될장소", PerformanceType.PERFORMANCE))
            ));
            when(advancePerformanceRepository.findAllForAutoComplete()).thenReturn(List.of(
                    new AutoCompleteData("1", "새공연", "새 장소", PerformanceType.PERFORMANCE)
            ));

            autoCompleteRedisService.uploadAutoCompleteData();

            assertThat(autoCompleteRedisRepo.findById("99_PERFORMANCE")).isEmpty();
            assertThat(autoCompleteRedisRepo.findById("1_PERFORMANCE")).isPresent();
        }

        @Test
        @DisplayName("DB 예외 발생 시 deleteAll만 실행되어 Redis가 비어있다")
        void dbException_redisBecomesEmpty() {
            autoCompleteRedisRepo.saveAll(List.of(
                    AutoCompleteDocument.from(new AutoCompleteData("1", "기존공연", "기존장소", PerformanceType.PERFORMANCE))
            ));
            when(advancePerformanceRepository.findAllForAutoComplete())
                    .thenThrow(new RuntimeException("DB 연결 오류"));

            assertThrows(RuntimeException.class,
                    () -> autoCompleteRedisService.uploadAutoCompleteData());

            java.util.Set<String> redisKeys = redisTemplate.keys("autoCompleteData:*");
            assertThat(redisKeys != null ? redisKeys.size() : 0).isEqualTo(0);
        }

        @Test
        @DisplayName("빈 데이터로 업로드 시 Redis도 비어있다")
        void emptyData_redisIsEmpty() {
            autoCompleteRedisService.uploadAutoCompleteData();

            java.util.Set<String> redisKeys = redisTemplate.keys("autoCompleteData:*");
            assertThat(redisKeys != null ? redisKeys.size() : 0).isEqualTo(0);
        }

        @Test
        @DisplayName("일반 공연과 해외 공연 데이터가 함께 저장된다")
        void upload_storesBothDomesticAndOverseaData() {
            when(advancePerformanceRepository.findAllForAutoComplete()).thenReturn(List.of(
                    new AutoCompleteData("1", "레미제라블", "예술의 전당", PerformanceType.PERFORMANCE)
            ));
            when(overseaAdvanceRepository.findAllForAutoComplete()).thenReturn(List.of(
                    new AutoCompleteData("TM-001", "Radiohead", "New York", PerformanceType.OVERSEA)
            ));

            autoCompleteRedisService.uploadAutoCompleteData();

            assertThat(autoCompleteRedisRepo.findById("1_PERFORMANCE")).isPresent();
            assertThat(autoCompleteRedisRepo.findById("TM-001_OVERSEA")).isPresent();
        }

        @Test
        @DisplayName("국내/해외 공연이 같은 id값을 가져도 서로 덮어쓰지 않고 둘 다 저장된다")
        void upload_sameIdAcrossDomesticAndOversea_bothPreserved() {
            when(advancePerformanceRepository.findAllForAutoComplete()).thenReturn(List.of(
                    new AutoCompleteData("1", "레미제라블", "예술의 전당", PerformanceType.PERFORMANCE)
            ));
            when(overseaAdvanceRepository.findAllForAutoComplete()).thenReturn(List.of(
                    new AutoCompleteData("1", "Radiohead", "New York", PerformanceType.OVERSEA)
            ));

            autoCompleteRedisService.uploadAutoCompleteData();

            assertThat(autoCompleteRedisRepo.findById("1_PERFORMANCE"))
                    .isPresent()
                    .get().extracting(AutoCompleteDocument::getTitle).isEqualTo("레미제라블");
            assertThat(autoCompleteRedisRepo.findById("1_OVERSEA"))
                    .isPresent()
                    .get().extracting(AutoCompleteDocument::getTitle).isEqualTo("Radiohead");
        }
    }

    // ═══════════════════════════════════════════════════════════════
    // Repository 검색 (EntityStream 기반 구현)
    // ═══════════════════════════════════════════════════════════════
    @Nested
    @DisplayName("Repository 검색 — title/venue 매칭 및 limit 5 검증")
    class RepositorySearch {

        @Test
        @DisplayName("title에 매칭되는 데이터를 반환한다")
        void titleSearch_returnsMatchingData() throws InterruptedException {
            autoCompleteRedisRepo.saveAll(List.of(
                    AutoCompleteDocument.from(new AutoCompleteData("1", "레미제라블", "예술의 전당", PerformanceType.PERFORMANCE))
            ));
            Thread.sleep(1000);

            List<AutoCompleteDocument> results = autoCompleteRedisRepo.findByTitleTextSearch("레미");

            assertThat(results).hasSize(1);
            assertThat(results.get(0).getTitle()).isEqualTo("레미제라블");
            assertThat(results.get(0).getVenue()).isEqualTo("예술의 전당");
        }

        @Test
        @DisplayName("venue에 매칭되는 데이터를 반환한다")
        void venueSearch_returnsMatchingData() throws InterruptedException {
            autoCompleteRedisRepo.saveAll(List.of(
                    AutoCompleteDocument.from(new AutoCompleteData("1", "레미제라블", "예술의 전당", PerformanceType.PERFORMANCE)),
                    AutoCompleteDocument.from(new AutoCompleteData("2", "캣츠", "블루 스퀘어", PerformanceType.PERFORMANCE))
            ));
            Thread.sleep(1000);

            List<AutoCompleteDocument> results = autoCompleteRedisRepo.findByVenueTextSearch("퀘어");

            assertThat(results).hasSize(1);
            assertThat(results.get(0).getTitle()).isEqualTo("캣츠");
        }

        @Test
        @DisplayName("title 또는 venue 복합 검색 시 두 공연 모두 반환된다")
        void titleOrVenueSearch_returnsMultiple() throws InterruptedException {
            autoCompleteRedisRepo.saveAll(List.of(
                    AutoCompleteDocument.from(new AutoCompleteData("1", "레미제라블", "예술의 전당", PerformanceType.PERFORMANCE)),
                    AutoCompleteDocument.from(new AutoCompleteData("2", "레베카", "블루 스퀘어", PerformanceType.PERFORMANCE))
            ));
            Thread.sleep(1000);

            List<AutoCompleteDocument> results =
                    autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearch("레", "레");

            assertThat(results).hasSize(2);
        }

        @Test
        @DisplayName("매칭 데이터가 없으면 빈 리스트를 반환한다")
        void noMatch_returnsEmptyList() throws InterruptedException {
            autoCompleteRedisRepo.saveAll(List.of(
                    AutoCompleteDocument.from(new AutoCompleteData("1", "레미제라블", "예술의 전당", PerformanceType.PERFORMANCE))
            ));
            Thread.sleep(1000);

            List<AutoCompleteDocument> results =
                    autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearch("없는공연", "없는공연");

            assertThat(results).isEmpty();
        }

        @Test
        @DisplayName("매칭 데이터가 6개여도 limit(5) 적용으로 5개 이하가 반환된다")
        void limitFive_appliedWhenResultsExceedFive() throws InterruptedException {
            autoCompleteRedisRepo.saveAll(List.of(
                    AutoCompleteDocument.from(new AutoCompleteData("1", "레미제라블1", "장소1", PerformanceType.PERFORMANCE)),
                    AutoCompleteDocument.from(new AutoCompleteData("2", "레미제라블2", "장소2", PerformanceType.PERFORMANCE)),
                    AutoCompleteDocument.from(new AutoCompleteData("3", "레미제라블3", "장소3", PerformanceType.PERFORMANCE)),
                    AutoCompleteDocument.from(new AutoCompleteData("4", "레미제라블4", "장소4", PerformanceType.PERFORMANCE)),
                    AutoCompleteDocument.from(new AutoCompleteData("5", "레미제라블5", "장소5", PerformanceType.PERFORMANCE)),
                    AutoCompleteDocument.from(new AutoCompleteData("6", "레미제라블6", "장소6", PerformanceType.PERFORMANCE))
            ));
            Thread.sleep(1000);

            List<AutoCompleteDocument> results =
                    autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearch("레미", "레미");

            assertThat(results).hasSizeLessThanOrEqualTo(5);
        }

        @Test
        @DisplayName("performanceType을 지정하면 같은 키워드에 매칭돼도 해당 종류만 반환한다")
        void titleOrVenueSearchWithPerformanceType_filtersByType() throws InterruptedException {
            autoCompleteRedisRepo.saveAll(List.of(
                    AutoCompleteDocument.from(new AutoCompleteData("1", "레미제라블", "예술의 전당", PerformanceType.PERFORMANCE)),
                    AutoCompleteDocument.from(new AutoCompleteData("1", "레미제라블 월드투어", "London", PerformanceType.OVERSEA))
            ));
            Thread.sleep(1000);

            List<AutoCompleteDocument> domesticOnly = autoCompleteRedisRepo
                    .findByTitleTextSearchOrVenueTextSearchAndPerformanceType("레미", "레미", PerformanceType.PERFORMANCE);
            List<AutoCompleteDocument> overseaOnly = autoCompleteRedisRepo
                    .findByTitleTextSearchOrVenueTextSearchAndPerformanceType("레미", "레미", PerformanceType.OVERSEA);

            assertThat(domesticOnly).hasSize(1);
            assertThat(domesticOnly.get(0).getPerformanceType()).isEqualTo(PerformanceType.PERFORMANCE);
            assertThat(overseaOnly).hasSize(1);
            assertThat(overseaOnly.get(0).getPerformanceType()).isEqualTo(PerformanceType.OVERSEA);
        }
    }
}
