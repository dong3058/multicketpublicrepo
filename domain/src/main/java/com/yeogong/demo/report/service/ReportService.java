package com.yeogong.demo.report.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.report.port.ReportPort;
import com.yeogong.demo.exception.ResourceNotFoundException;

import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.report.Report;
import com.yeogong.demo.report.ReportEvent;
import com.yeogong.demo.report.ReportStatus;
import com.yeogong.demo.report.dto.ReportCreateRequest;
import com.yeogong.demo.report.dto.ReportDetailResponse;
import com.yeogong.demo.report.dto.ReportListRequest;
import com.yeogong.demo.report.dto.ReportListResponse;
import com.yeogong.demo.report.dto.ReportProcessRequest;
import com.yeogong.demo.util.annotation.RateLimited;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ReportService {

    private final ReportPort reportPort;
    private final PerformancePort performancePort;
    private final MemberService memberService;

    // create()에서 self.createWithReporter(...)로 프록시를 통해 호출하기 위한 self-injection —
    // @RateLimited는 AOP 프록시를 거쳐야 동작하는데, 같은 빈 안에서 this.createWithReporter(...)로
    // 직접 호출하면 프록시를 우회해 rate limit이 걸리지 않는다(PerformanceUpdateService의
    // self-invoke 패턴과 동일한 이유).
    @Lazy
    @Autowired
    private ReportService self;

    @Transactional
    public void create(ReportCreateRequest request) {
        Member reporter = memberService.securityMemberRead();
        self.createWithReporter(reporter, request);
    }

    /**
     * 신고 생성 본체. 창작자가 직접 등록한 공연(KOPIS 연동이 아닌 공연)만 신고 대상으로 허용한다 —
     * KOPIS 연동 공연·해외 공연(별도 엔티티라 애초에 이 API로 신고 대상이 될 수 없음)은 제외.
     *
     * <p>횟수제한 로직은 {@link RateLimited}(Bucket4j 기반)를 그대로 재사용한 것 — 신고자 1명당
     * 15분간 5건으로 제한한다. 하루 단위로 두면 짧은 시간에
     * 몰아서 신고를 남기는 도배성 어뷰징을 못 막기 때문에, 하루 총량이 아니라 짧은 창(15분) 안의
     * 순간적인 다량 신고를 막는 쪽으로 잡았다.</p>
     *
     * <p>공연 차단(노출 제외)은 이 신고 플로우와 별개다 — 회원이 원하면
     * {@code BlockController}(`POST/DELETE /api/blocks/{performanceId}`)를 통해 직접 차단·해제하며,
     * 신고했다고 해서 자동으로 차단되지는 않는다({@code docs/BLOCK_FLOW_DEV.md} 참고). 한때 신고
     * 저장 직후 자동으로 차단까지 되도록 구현했었지만 되돌렸다 — 신고는 "이 공연에 문제가 있다"는
     * 신고이고 차단은 "나는 이 공연을 보고 싶지 않다"는 개인 취향이라 서로 다른 관심사이며, 자동
     * 연동하면 신고만 하고 싶거나 차단만 하고 싶은 회원 양쪽을 지원할 수 없다.</p>
     */
    @RateLimited(key = "#reporter.id", prefix = "ratelimit:report:create:", capacity = 5, refillPeriodSeconds = 900)
    @Transactional
    public void createWithReporter(Member reporter, ReportCreateRequest request) {
        Performance performance = performancePort.findPerformanceById(request.getPerformanceId());
        Report.validateTarget(performance);
        reportPort.save(new Report(reporter, performance, request.getReason()));
    }

    @Transactional(readOnly = true)
    public ReportListResponse getAdminList(ReportListRequest request) {
        return reportPort.getList(request);
    }

    @Transactional(readOnly = true)
    public ReportDetailResponse getAdminDetail(Long id) {
        return ReportDetailResponse.from(findById(id));
    }

    /**
     * 신고를 COMPLETE(조치 완료) 또는 REJECT(반려) 처리한다. PENDING 상태의 신고에만 적용할 수 있고,
     * 이미 COMPLETED/REJECTED로 종료된 신고에 다시 보내면 400으로 거부된다({@code Inquiry}와 동일한
     * 재처리 방지 가드).
     *
     * <p>처리한 관리자와 소견은 반드시 함께 기록된다. task.md 1번에 따라 신고자·피신고자(창작자)에게
     * 처리 결과를 메일로 안내하던 기능은 제거했다 — 처리 결과 확인은 관리자 콘솔 조회로 대체한다.</p>
     */
    @Transactional
    public void process(Long id, ReportProcessRequest request) {
        Report report = findById(id);
        // 관리자 조회보다 먼저 막는다 — 이미 처리된 신고면 처리자 정보가 필요 없다.
        report.assertPending();

        Member admin = memberService.securityMemberRead();
        ReportStatus newStatus = toStatus(request.getEvent());
        report.markHandled(admin, request.getOpinion(), newStatus);
    }

    private ReportStatus toStatus(ReportEvent event) {
        return switch (event) {
            case COMPLETE -> ReportStatus.COMPLETED;
            case REJECT -> ReportStatus.REJECTED;
        };
    }

    private Report findById(Long id) {
        return reportPort.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 신고입니다. id=" + id));
    }
}
