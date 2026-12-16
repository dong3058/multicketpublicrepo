package com.yeogong.demo.report;

import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.report.exception.InvalidReportStatusTransitionException;
import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 공연 신고. 창작자가 직접 등록한 공연(KOPIS 연동이 아닌 공연)만 대상이 될 수 있다 — 대상 검증은
 * {@link com.yeogong.demo.report.service.ReportService}에서 한다(엔티티는 참조 무결성만 보장).
 *
 * <p>상태 전이는 {@link com.yeogong.demo.inquiry.Inquiry}처럼 PENDING에서만 출발해 COMPLETED/REJECTED로
 * 끝나는 2단계뿐이라 {@code Member}/{@code TicketOrder}/{@code Inquiry}가 쓰는 spring-statemachine까지는
 * 쓰지 않고, 서비스 계층의 단순 가드({@code status == PENDING} 확인)로 처리한다.</p>
 */
@Entity
@Getter
@NoArgsConstructor
public class Report extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_id", nullable = false)
    private Member reporter;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "performance_id", nullable = false)
    private Performance performance;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ReportReason reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private ReportStatus status;

    // 처리 전에는 셋 다 null — markHandled()가 한 번에 채운다.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "handled_by_id", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    private Member handledBy;

    @Column(columnDefinition = "TEXT")
    private String opinion;

    private LocalDateTime handledAt;

    /**
     * 신고 대상 검증 — 창작자가 직접 등록한 공연만 신고할 수 있다({@code Block}과 같은 제약).
     * KOPIS 연동 공연은 플랫폼 밖 정보라 신고해도 조치할 수 없다.
     */
    public static void validateTarget(Performance performance) {
        if (performance.isKopisLinked()) {
            throw new IllegalArgumentException(
                    "KOPIS 연동 공연은 신고할 수 없습니다. 창작자가 직접 등록한 공연만 신고 대상입니다. performanceId=" + performance.getId());
        }
    }

    public Report(Member reporter, Performance performance, ReportReason reason) {
        this.reporter = reporter;
        this.performance = performance;
        this.reason = reason;
        this.status = ReportStatus.PENDING;
    }

    public boolean isPending() {
        return this.status == ReportStatus.PENDING;
    }

    /** 이미 COMPLETED/REJECTED로 끝난 신고의 재처리를 막는다({@code Inquiry}와 동일한 재처리 방지 가드). */
    public void assertPending() {
        if (!isPending()) {
            throw new InvalidReportStatusTransitionException(
                    "이미 처리된 신고입니다. id=" + this.id + ", status=" + this.status);
        }
    }

    /** 처리 결과(담당자·소견·상태)를 기록하고 처리일자를 현재 시각으로 남긴다. */
    public void markHandled(Member handledBy, String opinion, ReportStatus status) {
        assertPending();
        this.handledBy = handledBy;
        this.opinion = opinion;
        this.status = status;
        this.handledAt = LocalDateTime.now();
    }
}
