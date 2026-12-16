package com.yeogong.demo.performancenotice.dto;

import com.yeogong.demo.performancenotice.PerformanceNotice;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;

@Schema(description = "공연 공지 항목")
public record PerformanceNoticeItemDto(
        @Schema(description = "공지 id — 다음 페이지 조회 시 cursorId로 전달", example = "42")
        Long noticeId,
        @Schema(description = "공연 id", example = "1")
        Long performanceId,
        @Schema(description = "대상 회차 id — 공연 전체 대상이면 null", example = "12")
        Long ticketDateId,
        @Schema(description = "대상 회차 일시(등록 시점 기준) — 공연 전체 대상이면 null")
        LocalDateTime ticketDateEnableDate,
        @Schema(description = "제목")
        String title,
        @Schema(description = "본문")
        String content,
        @Schema(description = "등록 시각")
        LocalDateTime createDate,
        @Schema(description = "마지막 수정 시각")
        LocalDateTime updateDate
) {
    public static PerformanceNoticeItemDto from(PerformanceNotice notice) {
        return new PerformanceNoticeItemDto(
                notice.getId(),
                notice.getPerformance().getId(),
                notice.getTicketDateId(),
                notice.getTicketDateEnableDate(),
                notice.getTitle(),
                notice.getContent(),
                notice.getCreateDate(),
                notice.getUpdateDate());
    }
}
