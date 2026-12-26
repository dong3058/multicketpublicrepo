package com.yeogong.demo.report.repository;

import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.report.Report;
import com.yeogong.demo.report.ReportReason;
import com.yeogong.demo.report.ReportStatus;
import com.yeogong.demo.report.dto.ReportListDto;
import com.yeogong.demo.report.dto.ReportListRequest;
import com.yeogong.demo.report.dto.ReportListResponse;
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
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ReportAdvanceRepository#getList} 실제 쿼리 검증.
 *
 * <ul>
 *   <li>실 PostgreSQL 사용 (Replace.NONE) — application-test.yaml 기반</li>
 *   <li>각 테스트는 기본 @Transactional 롤백으로 격리</li>
 *   <li>JpaConfig import → JPAQueryFactory + @EnableJpaAuditing 제공</li>
 * </ul>
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, ReportAdvanceRepository.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@DisplayName("ReportAdvanceRepository — getList 실제 쿼리 검증")
class ReportAdvanceRepositoryTest {

    @Autowired
    private TestEntityManager em;

    @Autowired
    private ReportAdvanceRepository reportAdvanceRepository;

    private Member reporter;
    private Member creator;
    private Performance performance;

    @BeforeEach
    void setUpBaseFixture() {
        reporter = persistMember("reporter@test.com", "신고자");
        creator = persistMember("creator@test.com", "창작자");
        performance = persistPerformance("테스트 공연", creator);

        em.flush();
        em.clear();
    }

    // ════════════════════════════════════════════════════════════════════
    //  기본 조회
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("기본 조회")
    class BasicQuery {

        @Test
        @DisplayName("신고 1건 → ReportListDto 1개, fetch join된 신고자 닉네임·공연 제목이 정확하다")
        void singleReport_returnsCorrectDto() {
            persistReport(reporter, performance, ReportReason.ETC);
            em.flush();
            em.clear();

            ReportListResponse response = reportAdvanceRepository.getList(new ReportListRequest());

            assertThat(response.getData()).hasSize(1);
            ReportListDto dto = response.getData().get(0);
            assertThat(dto.getPerformanceId()).isEqualTo(performance.getId());
            assertThat(dto.getPerformanceTitle()).isEqualTo("테스트 공연");
            assertThat(dto.getReporterNickName()).isEqualTo("신고자");
            assertThat(dto.getStatus()).isEqualTo(ReportStatus.PENDING);
        }

        @Test
        @DisplayName("결과는 id 내림차순(최신순)으로 정렬된다")
        void results_areOrderedByIdDesc() {
            Report first = persistReport(reporter, performance, ReportReason.ETC);
            Report second = persistReport(reporter, performance, ReportReason.ETC);
            Report third = persistReport(reporter, performance, ReportReason.ETC);
            em.flush();
            em.clear();

            List<Long> ids = reportAdvanceRepository.getList(new ReportListRequest())
                    .getData().stream().map(ReportListDto::getId).toList();

            assertThat(ids).containsExactly(third.getId(), second.getId(), first.getId());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  상태 필터
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("상태 필터")
    class StatusFilter {

        @Test
        @DisplayName("status=PENDING → PENDING인 신고만 반환하고 COMPLETED/REJECTED는 제외한다")
        void pendingFilter_excludesHandledReports() {
            persistReport(reporter, performance, ReportReason.ETC);
            persistReport(reporter, performance, ReportReason.ETC);
            Report completed = persistReport(reporter, performance, ReportReason.ETC);
            completed.markHandled(creator, "확인함", ReportStatus.COMPLETED);
            em.flush();
            em.clear();

            ReportListRequest request = new ReportListRequest();
            request.setStatus(ReportStatus.PENDING);

            List<ReportListDto> result = reportAdvanceRepository.getList(request).getData();

            assertThat(result).hasSize(2);
            assertThat(result).extracting(ReportListDto::getStatus)
                    .containsOnly(ReportStatus.PENDING);
        }

        @Test
        @DisplayName("status=REJECTED → REJECTED 처리된 신고만 반환한다")
        void rejectedFilter_returnsOnlyRejected() {
            persistReport(reporter, performance, ReportReason.ETC);
            Report rejected = persistReport(reporter, performance, ReportReason.ETC);
            rejected.markHandled(creator, "근거 부족", ReportStatus.REJECTED);
            em.flush();
            em.clear();

            ReportListRequest request = new ReportListRequest();
            request.setStatus(ReportStatus.REJECTED);

            List<ReportListDto> result = reportAdvanceRepository.getList(request).getData();

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getId()).isEqualTo(rejected.getId());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  공연 필터
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("공연 필터")
    class PerformanceFilter {

        @Test
        @DisplayName("performanceId 지정 → 해당 공연에 대한 신고만 반환한다")
        void performanceFilter_returnsOnlyMatchingPerformance() {
            Performance otherPerformance = persistPerformance("다른 공연", creator);
            persistReport(reporter, performance, ReportReason.ETC);
            persistReport(reporter, performance, ReportReason.ETC);
            persistReport(reporter, otherPerformance, ReportReason.ETC);
            em.flush();
            em.clear();

            ReportListRequest request = new ReportListRequest();
            request.setPerformanceId(performance.getId());

            List<ReportListDto> result = reportAdvanceRepository.getList(request).getData();

            assertThat(result).hasSize(2);
            assertThat(result).extracting(ReportListDto::getPerformanceId)
                    .containsOnly(performance.getId());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  생성일 필터
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("생성일 필터")
    class CreateDateFilter {

        @Test
        @DisplayName("createDate 지정 → 해당 날짜에 생성된 신고만 반환하고 다른 날짜는 제외한다")
        void createDateFilter_excludesOtherDates() {
            Report today = persistReport(reporter, performance, ReportReason.ETC);
            Report yesterday = persistReport(reporter, performance, ReportReason.ETC);
            em.flush();
            // create_date는 @CreatedDate(updatable=false)라 JPA dirty checking으로는 못 바꾸므로
            // 네이티브 쿼리로 직접 갱신해 "다른 날짜에 생성된 신고"를 재현한다.
            em.getEntityManager()
                    .createNativeQuery("UPDATE report SET create_date = :d WHERE id = :id")
                    .setParameter("d", LocalDate.now().minusDays(1).atTime(12, 0))
                    .setParameter("id", yesterday.getId())
                    .executeUpdate();
            em.clear();

            ReportListRequest request = new ReportListRequest();
            request.setCreateDate(LocalDate.now());

            List<ReportListDto> result = reportAdvanceRepository.getList(request).getData();

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getId()).isEqualTo(today.getId());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  커서 페이징
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("커서 페이징")
    class CursorPaging {

        @Test
        @DisplayName("cursorId=0(기본값) → 전체 신고를 반환한다")
        void cursorIdZero_returnsAllReports() {
            persistReport(reporter, performance, ReportReason.ETC);
            persistReport(reporter, performance, ReportReason.ETC);
            em.flush();
            em.clear();

            assertThat(reportAdvanceRepository.getList(new ReportListRequest()).getData()).hasSize(2);
        }

        @Test
        @DisplayName("cursorId가 중간 id면 그보다 작은(더 이전에 생성된) id만 반환된다")
        void cursorId_excludesLaterReports() {
            Report first = persistReport(reporter, performance, ReportReason.ETC);
            Report second = persistReport(reporter, performance, ReportReason.ETC);
            Report third = persistReport(reporter, performance, ReportReason.ETC);
            em.flush();
            em.clear();

            ReportListRequest request = new ReportListRequest();
            request.setCursorId(third.getId());

            List<ReportListDto> result = reportAdvanceRepository.getList(request).getData();

            assertThat(result).extracting(ReportListDto::getId)
                    .containsExactly(second.getId(), first.getId());
        }

        @Test
        @DisplayName("cursorId가 가장 작은 id와 같으면 빈 리스트를 반환한다")
        void cursorIdEqualToEarliestId_returnsEmpty() {
            Report only = persistReport(reporter, performance, ReportReason.ETC);
            em.flush();
            em.clear();

            ReportListRequest request = new ReportListRequest();
            request.setCursorId(only.getId());

            ReportListResponse response = reportAdvanceRepository.getList(request);

            assertThat(response.getData()).isEmpty();
            assertThat(response.getHasNext()).isFalse();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  hasNext 플래그
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("hasNext 플래그")
    class HasNextFlag {

        @Test
        @DisplayName("결과 11건 이상 → 목록은 10건만 반환, hasNext=true")
        void elevenResults_returnsTenItems_hasNextTrue() {
            for (int i = 0; i < 11; i++) {
                persistReport(reporter, performance, ReportReason.ETC);
            }
            em.flush();
            em.clear();

            ReportListResponse response = reportAdvanceRepository.getList(new ReportListRequest());

            assertThat(response.getData()).hasSize(10);
            assertThat(response.getHasNext()).isTrue();
        }

        @Test
        @DisplayName("결과 10건 이하 → 전체 반환, hasNext=false")
        void fewerResults_hasNextFalse() {
            for (int i = 0; i < 5; i++) {
                persistReport(reporter, performance, ReportReason.ETC);
            }
            em.flush();
            em.clear();

            ReportListResponse response = reportAdvanceRepository.getList(new ReportListRequest());

            assertThat(response.getData()).hasSize(5);
            assertThat(response.getHasNext()).isFalse();
        }
    }

    // ══════════════════════════════════════════════════════════════════
    //  헬퍼 — 엔티티 생성·영속화
    // ══════════════════════════════════════════════════════════════════

    private Member persistMember(String email, String nickName) {
        return em.persist(Member.builder()
                .email(email)
                .nickName(nickName)
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
    }

    private Performance persistPerformance(String title, Member creator) {
        // kopisId를 넣지 않는다 — Report는 창작자가 직접 등록한(=KOPIS 연동이 아닌) 공연만 대상이다.
        Performance perf = Performance.builder()
                .title(title)
                .venue_name("테스트 공연장")
                .area("서울특별시")
                .member(creator)
                .build();
        return em.persist(perf);
    }

    private Report persistReport(Member reporter, Performance performance, ReportReason reason) {
        return em.persist(new Report(reporter, performance, reason));
    }
}
