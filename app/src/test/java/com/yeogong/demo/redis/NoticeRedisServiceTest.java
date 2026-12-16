package com.yeogong.demo.redis;

import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.appversion.AppPlatform;
import com.yeogong.demo.appversion.dto.AppVersionResponse;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.redis.service.NoticeRedisService;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.notice.NoticeType;
import com.yeogong.demo.notice.dto.NoticeResponse;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.service.KopisScheduler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 실제 Redis(localhost:6379) 연결 기반 통합 테스트 — {@link NoticeRedisService}.
 *
 * <p>docs/NOTICE_URGENT_POLLING_FLOW.md 참고. 단일 키("notice:urgent")에 만료 안 된 긴급 공지
 * 전체를 JSON 배열로 저장하고(사용자 요청으로 "최신 1건"에서 "만료 안 된 전체"로 바뀜), TTL을 그중
 * 가장 이른 expireDate까지 남은 시간으로 맞추는 게 핵심이라, StringRedisTemplate을 mock으로 바꿔서는
 * TTL·SETNX 동작을 의미 있게 검증할 수 없다(test-writing 스킬 — Redis 관여 코드는 항상 실제 Redis).</p>
 *
 * <ul>
 *   <li>KopisScheduler                : @PostConstruct 배치 실행 방지용 MockBean</li>
 *   <li>AdvancePerformanceRepository  : Redis 동작만 검증하기 위한 MockBean (NoticeRedisInitializer가
 *       기동 시 NoticeService.getActiveUrgentNotices()를 호출하지만 이는 NoticeRepository만 타므로
 *       실제로는 불필요한 의존성 — 다른 통합 테스트와의 컨벤션 일관성을 위해 유지)</li>
 *   <li>OverseaAdvanceRepository      : 위와 동일한 이유로 MockBean</li>
 * </ul>
 */
@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class})
@ActiveProfiles("test")
class NoticeRedisServiceTest {

    private static final String URGENT_NOTICE_KEY = "notice:urgent";

    @MockBean private KopisScheduler kopisScheduler;
    @MockBean private AdvancePerformanceRepository advancePerformanceRepository;
    @MockBean private OverseaAdvanceRepository overseaAdvanceRepository;

    @Autowired private NoticeRedisService noticeRedisService;
    @Autowired private StringRedisTemplate redisTemplate;

    @AfterEach
    void cleanup() {
        redisTemplate.delete(URGENT_NOTICE_KEY);
    }

    private static final AppVersionResponse TEST_APP_VERSION_RESPONSE = AppVersionResponse.of(
            1L, AppPlatform.IOS, "1.0.0", LocalDate.now(), null, LocalDateTime.now());

    private NoticeResponse buildResponse(Long id, NoticeType type, String content, LocalDateTime expireDate) {
        return NoticeResponse.of(id, type, "제목", content, LocalDateTime.now(), expireDate,
                null, null, List.of(), MemberType.AUDIENCE, TEST_APP_VERSION_RESPONSE);
    }

    // ════════════════════════════════════════════════════════════════════
    //  saveUrgentNotices / getUrgentNotices — 기본 round-trip
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("saveUrgentNotices → getUrgentNotices — round-trip")
    class RoundTripTests {

        @Test
        @DisplayName("저장한 목록을 그대로 조회할 수 있다")
        void saveThenGet_returnsSameData() {
            List<NoticeResponse> responses = List.of(
                    buildResponse(1L, NoticeType.URGENT, "서버 점검 안내", LocalDateTime.now().plusHours(1)),
                    buildResponse(2L, NoticeType.APP_UPDATE, "업데이트 안내", LocalDateTime.now().plusHours(2)));

            noticeRedisService.saveUrgentNotices(responses);
            Optional<List<NoticeResponse>> result = noticeRedisService.getUrgentNotices();

            assertThat(result).isPresent();
            assertThat(result.get()).hasSize(2);
            assertThat(result.get()).extracting(NoticeResponse::getId).containsExactly(1L, 2L);
        }

        @Test
        @DisplayName("빈 리스트도 저장하고 그대로 조회할 수 있다")
        void saveEmptyList_returnsEmptyListOnGet() {
            noticeRedisService.saveUrgentNotices(List.of());

            Optional<List<NoticeResponse>> result = noticeRedisService.getUrgentNotices();

            assertThat(result).contains(List.of());
        }

        @Test
        @DisplayName("키가 없으면 empty를 반환한다")
        void get_whenKeyAbsent_returnsEmpty() {
            Optional<List<NoticeResponse>> result = noticeRedisService.getUrgentNotices();

            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("TTL이 가장 이른 expireDate까지 남은 시간으로 설정된다")
        void save_setsTtlBasedOnEarliestExpireDate() {
            LocalDateTime earlier = LocalDateTime.now().plusMinutes(10);
            LocalDateTime later = LocalDateTime.now().plusMinutes(30);
            List<NoticeResponse> responses = List.of(
                    buildResponse(1L, NoticeType.URGENT, "늦게 끝남", later),
                    buildResponse(2L, NoticeType.APP_UPDATE, "일찍 끝남", earlier));

            noticeRedisService.saveUrgentNotices(responses);
            Long ttlSeconds = redisTemplate.getExpire(URGENT_NOTICE_KEY, TimeUnit.SECONDS);

            assertThat(ttlSeconds).isNotNull();
            long expectedSeconds = ChronoUnit.SECONDS.between(LocalDateTime.now(), earlier);
            // 테스트 실행 중 흐른 시간만큼의 오차를 허용한다.
            assertThat(ttlSeconds).isBetween(expectedSeconds - 5, expectedSeconds + 1);
        }

        @Test
        @DisplayName("null 리스트는 저장하지 않는다 — 방어적 체크")
        void save_nullList_doesNotSave() {
            noticeRedisService.saveUrgentNotices(null);

            assertThat(noticeRedisService.getUrgentNotices()).isEmpty();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  saveUrgentNotices — 무조건 덮어쓰기 (관리자 신규 등록 경로)
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("saveUrgentNotices — 무조건 덮어쓰기")
    class OverwriteTests {

        @Test
        @DisplayName("이미 값이 있어도 새 값으로 덮어쓴다")
        void save_overwritesExistingValue() {
            noticeRedisService.saveUrgentNotices(List.of(
                    buildResponse(1L, NoticeType.URGENT, "이전 공지", LocalDateTime.now().plusHours(1))));

            noticeRedisService.saveUrgentNotices(List.of(
                    buildResponse(2L, NoticeType.APP_UPDATE, "새 공지", LocalDateTime.now().plusHours(2))));

            Optional<List<NoticeResponse>> result = noticeRedisService.getUrgentNotices();
            assertThat(result).isPresent();
            assertThat(result.get()).extracting(NoticeResponse::getId).containsExactly(2L);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  saveUrgentNoticesIfAbsent — SETNX (폴링 write-back 경로)
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("saveUrgentNoticesIfAbsent — 이미 존재하면 덮어쓰지 않는다(SETNX)")
    class SaveIfAbsentTests {

        @Test
        @DisplayName("키가 비어 있으면 정상적으로 저장된다")
        void saveIfAbsent_whenKeyEmpty_saves() {
            noticeRedisService.saveUrgentNoticesIfAbsent(List.of(
                    buildResponse(1L, NoticeType.URGENT, "최초 write-back", LocalDateTime.now().plusHours(1))));

            Optional<List<NoticeResponse>> result = noticeRedisService.getUrgentNotices();
            assertThat(result).isPresent();
            assertThat(result.get()).extracting(NoticeResponse::getId).containsExactly(1L);
        }

        @Test
        @DisplayName("키가 이미 있으면 나중에 도착한 값으로 덮어쓰지 않는다")
        void saveIfAbsent_whenKeyPresent_doesNotOverwrite() {
            noticeRedisService.saveUrgentNoticesIfAbsent(List.of(
                    buildResponse(1L, NoticeType.URGENT, "먼저 도착한 값", LocalDateTime.now().plusHours(1))));

            // 동시에 캐시 미스를 겪은 다른 폴링 요청이 뒤늦게 write-back을 시도하는 상황을 흉내낸다.
            noticeRedisService.saveUrgentNoticesIfAbsent(List.of(
                    buildResponse(2L, NoticeType.APP_UPDATE, "나중에 도착한 값", LocalDateTime.now().plusHours(2))));

            Optional<List<NoticeResponse>> result = noticeRedisService.getUrgentNotices();
            assertThat(result).isPresent();
            assertThat(result.get()).extracting(NoticeResponse::getId).containsExactly(1L);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  evictUrgentNotice — 관리자 등록/수정/삭제 시 캐시 무효화 (task.md 1번)
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("evictUrgentNotice — 캐시 무효화")
    class EvictTests {

        @Test
        @DisplayName("캐시에 값이 있으면 삭제되어 이후 조회 시 empty가 된다")
        void evict_whenPresent_removesKey() {
            noticeRedisService.saveUrgentNotices(List.of(
                    buildResponse(1L, NoticeType.URGENT, "관리자가 수정할 공지", LocalDateTime.now().plusHours(1))));

            noticeRedisService.evictUrgentNotice();

            assertThat(noticeRedisService.getUrgentNotices()).isEmpty();
        }

        @Test
        @DisplayName("캐시가 비어 있어도 예외 없이 동작한다")
        void evict_whenAbsent_doesNotThrow() {
            noticeRedisService.evictUrgentNotice();

            assertThat(noticeRedisService.getUrgentNotices()).isEmpty();
        }
    }
}
