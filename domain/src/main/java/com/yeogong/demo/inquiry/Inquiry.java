package com.yeogong.demo.inquiry;

import com.yeogong.demo.exception.AccessForbiddenException;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Entity
@Getter
@NoArgsConstructor
public class Inquiry extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "member_id", nullable = false)
    private Member writer;

    @Column(nullable = false)
    private String title;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private InquiryStatus inquiryStatus;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private InquiryType inquiryType;

    private Long inquiryRefId;

    /** 문의를 처리(COMPLETE/REJECT)한 관리자. 처리 전에는 null. */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "responder_id", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    private Member responder;

    /** 처리한 관리자의 응답 내용. 처리 전에는 null. */
    @Column(columnDefinition = "TEXT")
    private String responseContent;

    /** 응답(처리) 일자. 처리 전에는 null. */
    private LocalDateTime responseDate;

    public Inquiry(Member writer, String title, String description, InquiryType inquiryType, Long inquiryRefId) {
        this.writer = writer;
        this.title = title;
        this.description = description;
        this.inquiryStatus = InquiryStatus.PENDING;
        this.inquiryType = inquiryType;
        this.inquiryRefId = inquiryRefId;
    }

    /** 작성자 본인만 자기 문의를 볼 수 있다. */
    public void assertWrittenBy(Long memberId) {
        if (!this.writer.getId().equals(memberId)) {
            throw new AccessForbiddenException("본인이 작성한 문의만 조회할 수 있습니다.");
        }
    }

    public void updateStatus(InquiryStatus status) {
        this.inquiryStatus = status;
    }

    /** 응답자·응답 내용을 기록하고 응답일자를 현재 시각으로 남긴다. COMPLETE/REJECT 처리 시 필수로 호출된다. */
    public void recordResponse(Member responder, String responseContent) {
        this.responder = responder;
        this.responseContent = responseContent;
        this.responseDate = LocalDateTime.now();
    }
}
