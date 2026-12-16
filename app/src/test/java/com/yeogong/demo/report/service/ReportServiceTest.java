package com.yeogong.demo.report.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.report.port.ReportPort;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.report.Report;
import com.yeogong.demo.report.ReportEvent;
import com.yeogong.demo.report.ReportReason;
import com.yeogong.demo.report.ReportStatus;
import com.yeogong.demo.report.dto.ReportCreateRequest;
import com.yeogong.demo.report.dto.ReportListRequest;
import com.yeogong.demo.report.dto.ReportListResponse;
import com.yeogong.demo.report.dto.ReportProcessRequest;
import com.yeogong.demo.report.exception.InvalidReportStatusTransitionException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ReportServiceTest {

    @Mock private ReportPort reportPort;
    @Mock private PerformancePort performancePort;
    @Mock private MemberService memberService;
    @Mock private ReportService self;

    @InjectMocks private ReportService reportService;

    @BeforeEach
    void setUp() {
        // @Lazy @Autowired 필드라 Mockito 생성자 주입 대상이 아니므로 직접 세팅한다
        // (PerformanceUpdateService의 self-invoke 테스트 패턴과 동일).
        ReflectionTestUtils.setField(reportService, "self", self);
    }

    // ════════════════════════════════════════════════════════════════════
    //  create — self 프록시로 위임하는지 확인
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("create — securityMemberRead로 읽은 신고자를 self.createWithReporter로 위임")
    class CreateTests {

        @Test
        @DisplayName("securityMemberRead가 반환한 신고자와 요청을 그대로 self에 위임한다")
        void create_delegatesToSelfWithReporter() {
            Member reporter = buildMember(1L, "관객", "audience@test.com");
            ReportCreateRequest request = buildCreateRequest(10L, ReportReason.COPYRIGHT_INFRINGEMENT);
            when(memberService.securityMemberRead()).thenReturn(reporter);

            reportService.create(request);

            verify(self).createWithReporter(reporter, request);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  createWithReporter — 신고 생성 본체 (@RateLimited 대상이라 self를 거치지 않고 직접 호출해 검증)
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("createWithReporter — KOPIS 연동 공연은 신고 대상에서 제외")
    class CreateWithReporterTests {

        @Test
        @DisplayName("창작자가 직접 등록한 공연(kopisId 없음)은 정상적으로 신고가 저장된다")
        void createWithReporter_nonKopisPerformance_savesReport() {
            Member reporter = buildMember(1L, "관객", "audience@test.com");
            Performance performance = stubNonKopisPerformance(10L);
            ReportCreateRequest request = buildCreateRequest(10L, ReportReason.COPYRIGHT_INFRINGEMENT);
            when(performancePort.findPerformanceById(10L)).thenReturn(performance);

            reportService.createWithReporter(reporter, request);

            verify(reportPort).save(argThat(report ->
                    report.getReporter().equals(reporter) &&
                    report.getPerformance().equals(performance) &&
                    report.getReason() == ReportReason.COPYRIGHT_INFRINGEMENT &&
                    report.getStatus() == ReportStatus.PENDING
            ));
        }

        @Test
        @DisplayName("KOPIS 연동 공연(kopisId 있음)을 신고하면 IllegalArgumentException이 발생하고 저장되지 않는다")
        void createWithReporter_kopisPerformance_throws() {
            Member reporter = buildMember(1L, "관객", "audience@test.com");
            Performance performance = stubKopisPerformance(10L);
            ReportCreateRequest request = buildCreateRequest(10L, ReportReason.COPYRIGHT_INFRINGEMENT);
            when(performancePort.findPerformanceById(10L)).thenReturn(performance);

            assertThatThrownBy(() -> reportService.createWithReporter(reporter, request))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("KOPIS");

            verify(reportPort, never()).save(any());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  process — COMPLETE/REJECT 처리, 재처리 방지 (task.md 1번: 메일 발송 없음)
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("process — 처리 결과 기록")
    class ProcessTests {

        @Test
        @DisplayName("PENDING 신고를 COMPLETE 처리하면 담당자·소견·상태가 기록된다")
        void process_complete_marksHandled() {
            Member reporter = buildMember(1L, "관객", "audience@test.com");
            Member admin = buildMember(99L, "관리자", "admin@test.com");
            Performance performance = stubNonKopisPerformance(10L);
            Report report = buildReport(1L, reporter, performance, ReportReason.INAPPROPRIATE_CONTENT);
            ReportProcessRequest request = buildProcessRequest(ReportEvent.COMPLETE, "확인 후 조치했습니다");

            when(reportPort.findById(1L)).thenReturn(Optional.of(report));
            when(memberService.securityMemberRead()).thenReturn(admin);

            reportService.process(1L, request);

            assertThat(report.getStatus()).isEqualTo(ReportStatus.COMPLETED);
            assertThat(report.getHandledBy()).isEqualTo(admin);
            assertThat(report.getOpinion()).isEqualTo("확인 후 조치했습니다");
            assertThat(report.getHandledAt()).isNotNull();
        }

        @Test
        @DisplayName("REJECT 처리 시 상태가 REJECTED로 기록된다")
        void process_reject_marksRejected() {
            Member reporter = buildMember(1L, "관객", "audience@test.com");
            Member admin = buildMember(99L, "관리자", "admin@test.com");
            Performance performance = stubNonKopisPerformance(10L);
            Report report = buildReport(1L, reporter, performance, ReportReason.INAPPROPRIATE_CONTENT);
            ReportProcessRequest request = buildProcessRequest(ReportEvent.REJECT, "근거 부족");

            when(reportPort.findById(1L)).thenReturn(Optional.of(report));
            when(memberService.securityMemberRead()).thenReturn(admin);

            reportService.process(1L, request);

            assertThat(report.getStatus()).isEqualTo(ReportStatus.REJECTED);
        }

        @Test
        @DisplayName("이미 처리된(PENDING이 아닌) 신고를 다시 처리하려 하면 예외가 발생하고 아무 것도 바뀌지 않는다")
        void process_alreadyHandled_throws() {
            Member reporter = buildMember(1L, "관객", "audience@test.com");
            Member admin = buildMember(99L, "관리자", "admin@test.com");
            Performance performance = stubNonKopisPerformance(10L);
            Report report = buildReport(1L, reporter, performance, ReportReason.INAPPROPRIATE_CONTENT);
            report.markHandled(admin, "이미 처리됨", ReportStatus.COMPLETED);
            ReportProcessRequest request = buildProcessRequest(ReportEvent.REJECT, "다시 처리 시도");

            when(reportPort.findById(1L)).thenReturn(Optional.of(report));

            assertThatThrownBy(() -> reportService.process(1L, request))
                    .isInstanceOf(InvalidReportStatusTransitionException.class);

            verify(memberService, never()).securityMemberRead();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  관리자 목록/상세 조회 — 리포지토리 위임
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getAdminList/getAdminDetail — 리포지토리 위임")
    class AdminReadTests {

        @Test
        @DisplayName("getAdminList는 요청을 그대로 ReportAdvanceRepository에 위임한다")
        void getAdminList_delegatesToAdvanceRepository() {
            ReportListRequest request = new ReportListRequest();
            ReportListResponse response = new ReportListResponse(java.util.List.of(), false);
            when(reportPort.getList(request)).thenReturn(response);

            ReportListResponse result = reportService.getAdminList(request);

            assertThat(result).isSameAs(response);
        }

        @Test
        @DisplayName("존재하지 않는 신고 ID로 상세 조회 시 예외가 발생한다")
        void getAdminDetail_notFound_throws() {
            when(reportPort.findById(999L)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> reportService.getAdminDetail(999L))
                    .isInstanceOf(RuntimeException.class);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  헬퍼
    // ════════════════════════════════════════════════════════════════════

    private Member buildMember(Long id, String nickName, String email) {
        Member member = Member.builder()
                .email(email)
                .nickName(nickName)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .loginType(LoginType.LOCAL)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
        ReflectionTestUtils.setField(member, "id", id);
        return member;
    }

    private ReportCreateRequest buildCreateRequest(Long performanceId, ReportReason reason) {
        ReportCreateRequest request = new ReportCreateRequest();
        ReflectionTestUtils.setField(request, "performanceId", performanceId);
        ReflectionTestUtils.setField(request, "reason", reason);
        return request;
    }

    private ReportProcessRequest buildProcessRequest(ReportEvent event, String opinion) {
        ReportProcessRequest request = new ReportProcessRequest();
        ReflectionTestUtils.setField(request, "event", event);
        ReflectionTestUtils.setField(request, "opinion", opinion);
        return request;
    }

    private Report buildReport(Long id, Member reporter, Performance performance, ReportReason reason) {
        Report report = new Report(reporter, performance, reason);
        ReflectionTestUtils.setField(report, "id", id);
        return report;
    }

    /** kopisId가 null인 일반 자체 공연 (창작자 없음). 테스트마다 실제로 쓰는 getter가 달라
     *  strict stubbing의 UnnecessaryStubbingException을 피하려 lenient로 등록한다. */
    private Performance stubNonKopisPerformance(Long id) {
        return stubNonKopisPerformance(id, null);
    }

    private Performance stubNonKopisPerformance(Long id, Member creator) {
        Performance performance = mock(Performance.class);
        lenient().when(performance.getId()).thenReturn(id);
        lenient().when(performance.isKopisLinked()).thenReturn(false);
        lenient().when(performance.getTitle()).thenReturn("테스트 공연");
        lenient().when(performance.getMember()).thenReturn(creator);
        return performance;
    }

    /** kopisId가 존재하는 KOPIS 연동 공연 */
    private Performance stubKopisPerformance(Long id) {
        Performance performance = mock(Performance.class);
        lenient().when(performance.getId()).thenReturn(id);
        lenient().when(performance.isKopisLinked()).thenReturn(true);
        return performance;
    }
}
