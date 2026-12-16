package com.yeogong.demo.performance.overseas.redis;

import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.performance.dto.AutoCompleteData;
import com.yeogong.demo.performance.repository.AutoCompleteDocument;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.repository.AutoCompleteRedisRepo;
import com.yeogong.demo.performance.service.KopisScheduler;
import com.yeogong.demo.redis.service.AutoCompleteRedisService;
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
class OverseaAutoCompleteRedisIntegrationTest {

    @MockBean private KopisScheduler kopisScheduler;
    @MockBean private AdvancePerformanceRepository advancePerformanceRepository;
    @MockBean private OverseaAdvanceRepository overseaAdvanceRepository;

    @Autowired private AutoCompleteRedisService autoCompleteRedisService;
    @Autowired private AutoCompleteRedisRepo autoCompleteRedisRepo;
    @Autowired private StringRedisTemplate redisTemplate;

    private static final String KEY_PATTERN = "autoCompleteData:*";

    @BeforeEach
    void setUp() {
        autoCompleteRedisRepo.deleteAll();
        when(advancePerformanceRepository.findAllForAutoComplete()).thenReturn(List.of());
        when(overseaAdvanceRepository.findAllForAutoComplete()).thenReturn(List.of());
    }

    private int countRedisKeys() {
        java.util.Set<String> keys = redisTemplate.keys(KEY_PATTERN);
        return keys != null ? keys.size() : 0;
    }

    // ═══════════════════════════════════════════════════════════════
    // uploadAutoCompleteData (해외 공연 포함)
    // ═══════════════════════════════════════════════════════════════
    @Nested
    @DisplayName("uploadAutoCompleteData — 해외 공연 Redis 연동")
    class UploadOverseaAutoCompleteData {

        @Test
        @DisplayName("해외 공연 데이터가 Redis에 저장된다")
        void upload_storesDataInRedis() {
            when(overseaAdvanceRepository.findAllForAutoComplete()).thenReturn(List.of(
                    new AutoCompleteData("TM-001", "Radiohead", "New York", PerformanceType.OVERSEA),
                    new AutoCompleteData("TM-002", "Coldplay", "London", PerformanceType.OVERSEA)
            ));

            autoCompleteRedisService.uploadAutoCompleteData();

            assertThat(countRedisKeys()).isEqualTo(2);
            assertThat(autoCompleteRedisRepo.findById("TM-001_OVERSEA")).isPresent();
            assertThat(autoCompleteRedisRepo.findById("TM-002_OVERSEA")).isPresent();
        }

        @Test
        @DisplayName("빈 데이터로 업로드 시 Redis도 비어있다")
        void emptyData_redisIsEmpty() {
            autoCompleteRedisService.uploadAutoCompleteData();

            assertThat(countRedisKeys()).isEqualTo(0);
        }

        @Test
        @DisplayName("해외 DB 예외 발생 시 예외가 전파된다")
        void dbException_propagatesException() {
            when(overseaAdvanceRepository.findAllForAutoComplete())
                    .thenThrow(new RuntimeException("DB 연결 오류"));

            assertThrows(RuntimeException.class,
                    () -> autoCompleteRedisService.uploadAutoCompleteData());
        }
    }

    // ═══════════════════════════════════════════════════════════════
    // Repository 검색 (EntityStream 기반 구현)
    // ═══════════════════════════════════════════════════════════════
    @Nested
    @DisplayName("Repository 검색 — 해외 공연 title/venue 매칭 및 limit 5 검증")
    class RepositorySearch {

        @Test
        @DisplayName("title에 매칭되는 해외 공연을 반환한다")
        void titleSearch_returnsMatchingData() throws InterruptedException {
            autoCompleteRedisRepo.saveAll(List.of(
                    AutoCompleteDocument.from(new AutoCompleteData("TM-001", "Radiohead", "New York", PerformanceType.OVERSEA))
            ));
            Thread.sleep(1000);

            List<AutoCompleteDocument> results =
                    autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearch("Radio", "Radio");

            assertThat(results).hasSize(1);
            assertThat(results.get(0).getTitle()).isEqualTo("Radiohead");
            assertThat(results.get(0).getVenue()).isEqualTo("New York");
        }

        @Test
        @DisplayName("venue에 매칭되는 해외 공연을 반환한다")
        void venueSearch_returnsMatchingData() throws InterruptedException {
            autoCompleteRedisRepo.saveAll(List.of(
                    AutoCompleteDocument.from(new AutoCompleteData("TM-001", "Radiohead", "New York", PerformanceType.OVERSEA)),
                    AutoCompleteDocument.from(new AutoCompleteData("TM-002", "Coldplay", "London", PerformanceType.OVERSEA))
            ));
            Thread.sleep(1000);

            List<AutoCompleteDocument> results =
                    autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearch("London", "London");

            assertThat(results).hasSize(1);
            assertThat(results.get(0).getTitle()).isEqualTo("Coldplay");
        }

        @Test
        @DisplayName("title 또는 venue 복합 검색 시 해당 데이터가 모두 반환된다")
        void titleOrVenueSearch_returnsMultiple() throws InterruptedException {
            autoCompleteRedisRepo.saveAll(List.of(
                    AutoCompleteDocument.from(new AutoCompleteData("TM-001", "Radiohead", "New York", PerformanceType.OVERSEA)),
                    AutoCompleteDocument.from(new AutoCompleteData("TM-002", "Radiohead World Tour", "London", PerformanceType.OVERSEA)),
                    AutoCompleteDocument.from(new AutoCompleteData("TM-003", "Coldplay", "Tokyo", PerformanceType.OVERSEA))
            ));
            Thread.sleep(1000);

            List<AutoCompleteDocument> results =
                    autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearch("Radio", "Radio");

            assertThat(results).hasSize(2);
            assertThat(results).extracting(AutoCompleteDocument::getRefId)
                    .containsExactlyInAnyOrder("TM-001", "TM-002");
        }

        @Test
        @DisplayName("매칭 데이터가 없으면 빈 리스트를 반환한다")
        void noMatch_returnsEmptyList() throws InterruptedException {
            autoCompleteRedisRepo.saveAll(List.of(
                    AutoCompleteDocument.from(new AutoCompleteData("TM-001", "Radiohead", "New York", PerformanceType.OVERSEA))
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
                    AutoCompleteDocument.from(new AutoCompleteData("TM-001", "Radiohead 1", "New York", PerformanceType.OVERSEA)),
                    AutoCompleteDocument.from(new AutoCompleteData("TM-002", "Radiohead 2", "Chicago", PerformanceType.OVERSEA)),
                    AutoCompleteDocument.from(new AutoCompleteData("TM-003", "Radiohead 3", "Boston", PerformanceType.OVERSEA)),
                    AutoCompleteDocument.from(new AutoCompleteData("TM-004", "Radiohead 4", "Seattle", PerformanceType.OVERSEA)),
                    AutoCompleteDocument.from(new AutoCompleteData("TM-005", "Radiohead 5", "Austin", PerformanceType.OVERSEA)),
                    AutoCompleteDocument.from(new AutoCompleteData("TM-006", "Radiohead 6", "Denver", PerformanceType.OVERSEA))
            ));
            Thread.sleep(1000);

            List<AutoCompleteDocument> results =
                    autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearch("Radio", "Radio");

            assertThat(results).hasSizeLessThanOrEqualTo(5);
        }

        @Test
        @DisplayName("upsert 후 repo 메서드로 조회하면 저장된 데이터가 반환된다")
        void upsert_thenRepoFindsIt() throws InterruptedException {
            autoCompleteRedisService.upsert("TM-001", "Radiohead", "New York", PerformanceType.OVERSEA);
            Thread.sleep(1000);

            List<AutoCompleteDocument> results =
                    autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearch("Radio", "Radio");

            assertThat(results).hasSize(1);
            assertThat(results.get(0).getTitle()).isEqualTo("Radiohead");
        }

        @Test
        @DisplayName("remove 후 repo 메서드로 조회하면 빈 리스트를 반환한다")
        void remove_thenRepoReturnsEmpty() throws InterruptedException {
            autoCompleteRedisRepo.saveAll(List.of(
                    AutoCompleteDocument.from(new AutoCompleteData("TM-001", "Radiohead", "New York", PerformanceType.OVERSEA))
            ));
            Thread.sleep(1000);

            autoCompleteRedisService.remove("TM-001", PerformanceType.OVERSEA);
            Thread.sleep(500);

            List<AutoCompleteDocument> results =
                    autoCompleteRedisRepo.findByTitleTextSearchOrVenueTextSearch("Radio", "Radio");

            assertThat(results).isEmpty();
        }
    }
}
