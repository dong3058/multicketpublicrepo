package com.yeogong.demo.notice;

import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.appversion.AppPlatform;
import com.yeogong.demo.appversion.AppVersion;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.notice.Notice;
import com.yeogong.demo.notice.NoticeType;
import com.yeogong.demo.notice.repository.NoticeRepository;
import com.yeogong.demo.member.domain.MemberType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link NoticeRepository#findByTypeInAndExpireDateAfterOrderByCreateDateDesc} 실제 쿼리 검증.
 *
 * <p>task.md 2~3번 — 폴링 대상 타입(APP_UPDATE/URGENT/MAINTENANCE) 중 만료되지 않은 것 전부를
 * createDate 기준 최신순으로 반환하는 게 이 쿼리의 핵심이다(사용자 요청으로 "최신 1건"에서 "만료 안
 * 된 전체"로 바뀜). {@code NoticeServiceTest}는 이 리포지토리를 mock으로 대체하기 때문에 derived
 * query 문자열이 실제로 의도한 대로 동작하는지는 검증하지 못한다 — 그래서 실제 Postgres(Replace.NONE)에
 * 여러 건을 심어두고 검증한다.</p>
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@ActiveProfiles("test")
@DisplayName("NoticeRepository — 긴급 공지 폴링 쿼리 실제 쿼리 검증")
class NoticeRepositoryTest {

    private static final List<NoticeType> URGENT_POLL_TYPES = List.of(NoticeType.APP_UPDATE, NoticeType.URGENT, NoticeType.MAINTENANCE);

    @Autowired private NoticeRepository noticeRepository;
    @Autowired private TestEntityManager entityManager;
    @Autowired private JdbcTemplate jdbcTemplate;

    private AppVersion testAppVersion;

    @BeforeEach
    void setUpAppVersion() {
        testAppVersion = entityManager.persist(new AppVersion(AppPlatform.IOS, 1, 0, 0, LocalDate.now(), null));
    }

    @AfterEach
    void cleanup() {
        // notice_target_platform이 notice_id FK를 갖고 있어(ON DELETE CASCADE 아님), 자식부터 지운다.
        jdbcTemplate.update("DELETE FROM notice_target_platform");
        jdbcTemplate.update("DELETE FROM notice");
        jdbcTemplate.update("DELETE FROM app_version");
    }

    @Test
    @DisplayName("만료되지 않은 URGENT/APP_UPDATE가 여러 건이면 createDate 기준 최신순으로 전부 반환한다")
    void returnsAllActiveNoticesOrderedByCreateDateDesc() {
        LocalDateTime now = LocalDateTime.now();
        Long olderId = persistWithCreateDate(NoticeType.URGENT, "오래된 긴급 공지", now.plusHours(1), now.minusDays(2));
        Long newerId = persistWithCreateDate(NoticeType.APP_UPDATE, "최신 업데이트 공지", now.plusHours(1), now.minusHours(1));

        List<Notice> result = noticeRepository
                .findByTypeInAndExpireDateAfterOrderByCreateDateDesc(URGENT_POLL_TYPES, now);

        assertThat(result).extracting(Notice::getId).containsExactly(newerId, olderId);
    }

    @Test
    @DisplayName("만료일이 지난 공지는 제외되고, 만료 전인 공지만 반환된다")
    void excludesExpiredNotices() {
        LocalDateTime now = LocalDateTime.now();
        Long activeId = persistWithCreateDate(NoticeType.URGENT, "만료 전 공지", now.plusHours(1), now.minusDays(2));
        persistWithCreateDate(NoticeType.URGENT, "만료된 공지", now.minusMinutes(1), now.minusHours(1));

        List<Notice> result = noticeRepository
                .findByTypeInAndExpireDateAfterOrderByCreateDateDesc(URGENT_POLL_TYPES, now);

        assertThat(result).extracting(Notice::getId).containsExactly(activeId);
    }

    @Test
    @DisplayName("폴링 대상이 아닌 타입(SETTLEMENT_GUIDE 등)은 조회되지 않는다")
    void excludesNonPollingTypes() {
        Notice notice = new Notice(null, NoticeType.SETTLEMENT_GUIDE, "정산 안내", "정산 안내",
                LocalDateTime.now().plusYears(1), null, null, null, MemberType.AUDIENCE, testAppVersion);
        entityManager.persistAndFlush(notice);

        List<Notice> result = noticeRepository
                .findByTypeInAndExpireDateAfterOrderByCreateDateDesc(URGENT_POLL_TYPES, LocalDateTime.now());

        assertThat(result).isEmpty();
    }

    @Test
    @DisplayName("MAINTENANCE 타입도 폴링 대상에 포함된다(task.md 공지 관련 추가 지시 5번)")
    void includesMaintenanceType() {
        LocalDateTime now = LocalDateTime.now();
        Notice notice = new Notice(null, NoticeType.MAINTENANCE, "점검 안내", "점검 안내",
                now.plusHours(2), now, null, List.of(DeviceType.ALL), MemberType.AUDIENCE, testAppVersion);
        entityManager.persistAndFlush(notice);

        List<Notice> result = noticeRepository
                .findByTypeInAndExpireDateAfterOrderByCreateDateDesc(URGENT_POLL_TYPES, now);

        assertThat(result).extracting(Notice::getType).containsExactly(NoticeType.MAINTENANCE);
    }

    @Test
    @DisplayName("해당하는 공지가 하나도 없으면 빈 리스트를 반환한다")
    void returnsEmptyListWhenNoneMatch() {
        List<Notice> result = noticeRepository
                .findByTypeInAndExpireDateAfterOrderByCreateDateDesc(URGENT_POLL_TYPES, LocalDateTime.now());

        assertThat(result).isEmpty();
    }

    /**
     * createDate는 {@code @CreatedDate}(auditing)라 persist 시점 값으로 고정되므로, 정렬 검증을 위해
     * 저장 직후 JdbcTemplate으로 원하는 값을 직접 덮어쓴다. 영속성 컨텍스트에는 이 변경이 반영되지 않으므로
     * clear()로 캐시를 비워 이후 조회가 실제 DB 값을 다시 읽어오게 한다.
     */
    private Long persistWithCreateDate(NoticeType type, String content, LocalDateTime expireDate, LocalDateTime createDate) {
        Notice notice = new Notice(null, type, "제목", content, expireDate, null, null, List.of(DeviceType.ALL),
                MemberType.AUDIENCE, testAppVersion);
        entityManager.persistAndFlush(notice);
        jdbcTemplate.update("UPDATE notice SET create_date = ? WHERE id = ?", createDate, notice.getId());
        entityManager.clear();
        return notice.getId();
    }
}
