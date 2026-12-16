package com.yeogong.demo.notice.repository;

import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.appversion.AppPlatform;
import com.yeogong.demo.appversion.AppVersion;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.notice.Notice;
import com.yeogong.demo.notice.NoticeType;
import com.yeogong.demo.notice.dto.NoticeListDto;
import com.yeogong.demo.notice.dto.NoticeListRequest;
import com.yeogong.demo.notice.dto.NoticeListResponse;
import com.yeogong.demo.notice.dto.NoticePublicListRequest;
import com.yeogong.demo.notice.dto.NoticePublicListResponse;
import com.yeogong.demo.notice.dto.NoticeResponse;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link NoticeAdvanceRepository} 실제 쿼리 검증 (task.md 4·6·9번).
 *
 * <ul>
 *   <li>실 PostgreSQL 사용 (Replace.NONE) — application-test.yaml 기반</li>
 *   <li>JpaConfig import → JPAQueryFactory + @EnableJpaAuditing 제공</li>
 * </ul>
 */
@DataJpaTest
@org.springframework.test.context.ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, NoticeAdvanceRepository.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@DisplayName("NoticeAdvanceRepository — 실제 쿼리 검증")
class NoticeAdvanceRepositoryTest {

    private static final LocalDateTime FAR_FUTURE = LocalDateTime.now().plusYears(1);

    @Autowired
    private TestEntityManager em;

    @Autowired
    private NoticeAdvanceRepository noticeAdvanceRepository;

    private Member admin;
    private AppVersion testAppVersion;

    @BeforeEach
    void setUpBaseFixture() {
        admin = em.persist(Member.builder()
                .email("admin@test.com")
                .nickName("관리자")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.MASTER)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
        testAppVersion = em.persist(new AppVersion(AppPlatform.IOS, 1, 0, 0, LocalDate.now(), null));
        em.flush();
        em.clear();
    }

    // ════════════════════════════════════════════════════════════════════
    //  getList (관리자) — 기본 조회
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getList(관리자) — 기본 조회")
    class BasicQuery {

        @Test
        @DisplayName("공고 1건 → NoticeListDto 1개, fetch join된 작성자 id/email이 정확하다")
        void singleNotice_returnsCorrectDtoWithWriter() {
            persistNotice(NoticeType.SETTLEMENT_GUIDE, "정산 안내", FAR_FUTURE);
            em.flush();
            em.clear();

            NoticeListResponse response = noticeAdvanceRepository.getList(new NoticeListRequest());

            assertThat(response.getData()).hasSize(1);
            NoticeListDto dto = response.getData().get(0);
            assertThat(dto.getTitle()).isEqualTo("정산 안내");
            assertThat(dto.getWriterId()).isEqualTo(admin.getId());
            assertThat(dto.getWriterEmail()).isEqualTo("admin@test.com");
        }

        @Test
        @DisplayName("작성자가 없는(마이그레이션 이전) 공고는 writerId/writerEmail이 null이다")
        void noticeWithoutWriter_writerFieldsAreNull() {
            Notice notice = new Notice(null, NoticeType.SETTLEMENT_GUIDE, "정산 안내", "정산 안내", FAR_FUTURE, null, null, null,
                    MemberType.AUDIENCE, testAppVersion);
            em.persist(notice);
            em.flush();
            em.clear();

            NoticeListDto dto = noticeAdvanceRepository.getList(new NoticeListRequest()).getData().get(0);

            assertThat(dto.getWriterId()).isNull();
            assertThat(dto.getWriterEmail()).isNull();
        }

        @Test
        @DisplayName("결과는 id 내림차순(최신순)으로 정렬된다")
        void results_areOrderedByIdDesc() {
            Long firstId = persistNotice(NoticeType.SETTLEMENT_GUIDE, "공고1", FAR_FUTURE);
            Long secondId = persistNotice(NoticeType.SETTLEMENT_GUIDE, "공고2", FAR_FUTURE);
            Long thirdId = persistNotice(NoticeType.SETTLEMENT_GUIDE, "공고3", FAR_FUTURE);
            em.flush();
            em.clear();

            List<Long> ids = noticeAdvanceRepository.getList(new NoticeListRequest())
                    .getData().stream().map(NoticeListDto::getId).toList();

            assertThat(ids).containsExactly(thirdId, secondId, firstId);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  타입 필터
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("타입 필터")
    class TypeFilter {

        @Test
        @DisplayName("type 지정 → 해당 타입 공고만 반환한다")
        void typeFilter_returnsOnlyMatchingType() {
            persistNotice(NoticeType.CANCEL_REFUND_FREE, "무료 취소 규정", FAR_FUTURE);
            persistNotice(NoticeType.CANCEL_REFUND_PAID, "유료 취소 규정", FAR_FUTURE);
            em.flush();
            em.clear();

            NoticeListRequest request = new NoticeListRequest();
            request.setType(NoticeType.CANCEL_REFUND_FREE);

            List<NoticeListDto> result = noticeAdvanceRepository.getList(request).getData();

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getType()).isEqualTo(NoticeType.CANCEL_REFUND_FREE);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  만료일 필터
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("만료일 필터")
    class ExpireDateFilter {

        @Test
        @DisplayName("expireDate 지정 → 해당 날짜에 만료되는 공고만 반환하고 다른 날짜는 제외한다")
        void expireDateFilter_excludesOtherDates() {
            LocalDate today = LocalDate.now();
            Long expiresTodayId = persistNotice(NoticeType.URGENT, "오늘 만료", today.atTime(18, 0));
            persistNotice(NoticeType.URGENT, "내일 만료", today.plusDays(1).atTime(18, 0));
            em.flush();
            em.clear();

            NoticeListRequest request = new NoticeListRequest();
            request.setExpireDate(today);

            List<NoticeListDto> result = noticeAdvanceRepository.getList(request).getData();

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getId()).isEqualTo(expiresTodayId);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  커서 페이징 / hasNext
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("커서 페이징 / hasNext")
    class CursorPagingAndHasNext {

        @Test
        @DisplayName("cursorId가 중간 id면 그보다 작은 id만 반환된다")
        void cursorId_excludesLaterNotices() {
            Long firstId = persistNotice(NoticeType.SETTLEMENT_GUIDE, "공고1", FAR_FUTURE);
            Long secondId = persistNotice(NoticeType.SETTLEMENT_GUIDE, "공고2", FAR_FUTURE);
            Long thirdId = persistNotice(NoticeType.SETTLEMENT_GUIDE, "공고3", FAR_FUTURE);
            em.flush();
            em.clear();

            NoticeListRequest request = new NoticeListRequest();
            request.setCursorId(thirdId);

            List<NoticeListDto> result = noticeAdvanceRepository.getList(request).getData();

            assertThat(result).extracting(NoticeListDto::getId).containsExactly(secondId, firstId);
        }

        @Test
        @DisplayName("결과 11건 이상 → 목록은 10건만 반환, hasNext=true")
        void elevenResults_returnsTenItems_hasNextTrue() {
            for (int i = 0; i < 11; i++) {
                persistNotice(NoticeType.SETTLEMENT_GUIDE, "공고" + i, FAR_FUTURE);
            }
            em.flush();
            em.clear();

            NoticeListResponse response = noticeAdvanceRepository.getList(new NoticeListRequest());

            assertThat(response.getData()).hasSize(10);
            assertThat(response.getHasNext()).isTrue();
        }

        @Test
        @DisplayName("결과 10건 이하 → 전체 반환, hasNext=false")
        void fewerResults_hasNextFalse() {
            for (int i = 0; i < 5; i++) {
                persistNotice(NoticeType.SETTLEMENT_GUIDE, "공고" + i, FAR_FUTURE);
            }
            em.flush();
            em.clear();

            NoticeListResponse response = noticeAdvanceRepository.getList(new NoticeListRequest());

            assertThat(response.getData()).hasSize(5);
            assertThat(response.getHasNext()).isFalse();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  getPublicList — task.md(공지 관련 추가 지시 6번) 일반 화면 목록 조회
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getPublicList — 일반 화면용 목록 조회")
    class PublicListQuery {

        @Test
        @DisplayName("작성자 정보 없이 NoticeResponse로 반환하고, 만료 여부와 무관하게 전체를 최신순으로 반환한다")
        void returnsAllRegardlessOfExpiration_orderedByIdDesc() {
            LocalDateTime past = LocalDateTime.now().minusDays(10);
            Long expiredId = persistNotice(NoticeType.URGENT, "만료된 공지", past);
            Long activeId = persistNotice(NoticeType.SETTLEMENT_GUIDE, "정산 안내", FAR_FUTURE);
            em.flush();
            em.clear();

            NoticePublicListResponse response = noticeAdvanceRepository.getPublicList(new NoticePublicListRequest());

            assertThat(response.getData()).extracting(NoticeResponse::getId).containsExactly(activeId, expiredId);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  findCurrentOrUpcomingMaintenance — MaintenanceCacheService(점검 로컬 캐시)의 DB 조회
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("findCurrentOrUpcomingMaintenance")
    class FindCurrentOrUpcomingMaintenanceTests {

        @Test
        @DisplayName("현재 시각이 점검 시작~종료(expireDate) 구간 안이고 대상 플랫폼이 포함되면 반환한다")
        void currentlyActiveAndTargeted_returnsNotice() {
            LocalDateTime now = LocalDateTime.now();
            Long maintenanceId = persistMaintenance(now.minusHours(1), now.plusHours(1), List.of(DeviceType.IOS, DeviceType.ANDROID));
            em.flush();
            em.clear();

            Optional<Notice> result = noticeAdvanceRepository.findCurrentOrUpcomingMaintenance(DeviceType.IOS, now);

            assertThat(result).isPresent();
            assertThat(result.get().getId()).isEqualTo(maintenanceId);
        }

        @Test
        @DisplayName("대상 플랫폼에 포함되지 않으면 반환하지 않는다")
        void notTargeted_returnsEmpty() {
            LocalDateTime now = LocalDateTime.now();
            persistMaintenance(now.minusHours(1), now.plusHours(1), List.of(DeviceType.ANDROID));
            em.flush();
            em.clear();

            Optional<Notice> result = noticeAdvanceRepository.findCurrentOrUpcomingMaintenance(DeviceType.IOS, now);

            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("이미 종료된 점검은 반환하지 않는다")
        void ended_returnsEmpty() {
            LocalDateTime now = LocalDateTime.now();
            persistMaintenance(now.minusHours(2), now.minusHours(1), List.of(DeviceType.ALL));
            em.flush();
            em.clear();

            Optional<Notice> result = noticeAdvanceRepository.findCurrentOrUpcomingMaintenance(DeviceType.ALL, now);

            assertThat(result).isEmpty();
        }

        @Test
        @DisplayName("진행 중인 점검이 없으면 다음에 시작할 점검 중 가장 이른 것을 반환한다")
        void noneActive_returnsEarliestUpcoming() {
            LocalDateTime now = LocalDateTime.now();
            persistMaintenance(now.plusHours(3), now.plusHours(4), List.of(DeviceType.ALL));
            Long nextId = persistMaintenance(now.plusHours(1), now.plusHours(2), List.of(DeviceType.ALL));
            em.flush();
            em.clear();

            Optional<Notice> result = noticeAdvanceRepository.findCurrentOrUpcomingMaintenance(DeviceType.ALL, now);

            assertThat(result).map(Notice::getId).contains(nextId);
        }

        @Test
        @DisplayName("진행 중인 점검이 있으면 예정 점검보다 진행 중인 점검을 반환한다")
        void active_winsOverUpcoming() {
            LocalDateTime now = LocalDateTime.now();
            persistMaintenance(now.plusMinutes(30), now.plusHours(2), List.of(DeviceType.ALL));
            Long activeId = persistMaintenance(now.minusHours(1), now.plusHours(1), List.of(DeviceType.ALL));
            em.flush();
            em.clear();

            Optional<Notice> result = noticeAdvanceRepository.findCurrentOrUpcomingMaintenance(DeviceType.ALL, now);

            assertThat(result).map(Notice::getId).contains(activeId);
        }

        @Test
        @DisplayName("MAINTENANCE 타입이 아니면(URGENT 등) 매칭하지 않는다")
        void nonMaintenanceType_notMatched() {
            LocalDateTime now = LocalDateTime.now();
            persistNotice(NoticeType.URGENT, "긴급 공지", now.plusHours(1));
            em.flush();
            em.clear();

            Optional<Notice> result = noticeAdvanceRepository.findCurrentOrUpcomingMaintenance(DeviceType.ALL, now);

            assertThat(result).isEmpty();
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  헬퍼
    // ══════════════════════════════════════════════════════════════════

    private Long persistNotice(NoticeType type, String title, LocalDateTime expireDate) {
        Notice notice = new Notice(admin, type, title, title, expireDate, null, null, null,
                MemberType.AUDIENCE, testAppVersion);
        em.persist(notice);
        return notice.getId();
    }

    private Long persistMaintenance(LocalDateTime maintenanceStartDate, LocalDateTime expireDate, List<DeviceType> targetPlatforms) {
        Notice notice = new Notice(admin, NoticeType.MAINTENANCE, "점검 안내", "점검 안내",
                expireDate, maintenanceStartDate, null, targetPlatforms, MemberType.AUDIENCE, testAppVersion);
        em.persist(notice);
        return notice.getId();
    }
}
