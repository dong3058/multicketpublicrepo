package com.yeogong.demo.performancenotice;

import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.*;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 창작자가 자기 공연의 예매자에게 보내는 공연 전용 공지. 관리자용 {@code Notice}(앱 전체 공고)와는 대상·권한·수명이
 * 전혀 달라 별도 엔티티로 둔다. 삭제는 소프트 삭제 없이 행째 지운다(하드 삭제).
 */
@Entity
@Getter
@NoArgsConstructor
@Table(name = "performance_notice",
        indexes = @Index(name = "idx_performance_notice_performance_id", columnList = "performance_id, id"))
public class PerformanceNotice extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "performance_id", nullable = false)
    private Performance performance;

    // 특정 회차 예매자만 대상으로 한 공지면 그 회차 id, 공연 전체 예매자 대상이면 null.
    // 회차는 예매가 없으면 공연 수정 시 하드 삭제될 수 있어(PerformanceUpdateService) FK 없이 값만 보관하고,
    // 화면 표시용으로 등록 시점의 회차 일시를 함께 남긴다.
    @Column(name = "ticket_date_id")
    private Long ticketDateId;

    @Column(name = "ticket_date_enable_date")
    private LocalDateTime ticketDateEnableDate;

    @Column(nullable = false)
    private String title;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String content;

    @Builder
    public PerformanceNotice(Performance performance, Long ticketDateId, LocalDateTime ticketDateEnableDate,
                             String title, String content) {
        this.performance = performance;
        this.ticketDateId = ticketDateId;
        this.ticketDateEnableDate = ticketDateEnableDate;
        this.title = title;
        this.content = content;
    }

    // 대상 회차는 바꾸지 않는다 — 알림은 최초 등록 때 한 번만 나가므로, 대상만 바꾸면 이미 받은 사람과 볼 수 있는
    // 사람이 어긋난다.
    public void update(String title, String content) {
        this.title = title;
        this.content = content;
    }
}
