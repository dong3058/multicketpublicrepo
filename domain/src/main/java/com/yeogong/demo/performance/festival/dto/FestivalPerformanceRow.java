package com.yeogong.demo.performance.festival.dto;

import java.time.LocalDateTime;

/**
 * 축제 묶음 재계산·소속 변경에 쓰는 축제 공연 한 건. {@code festivalGroupId}는 지금 연결된 묶음(없으면 null),
 * {@code festivalGroupPinned}는 관리자가 소속을 정했는지다.
 */
public record FestivalPerformanceRow(
        Long id,
        String title,
        LocalDateTime startDate,
        LocalDateTime endDate,
        String posterUrl,
        Long festivalGroupId,
        boolean festivalGroupPinned
) {

    public int startYear() {
        return startDate.getYear();
    }

    /** 종료일이 없으면(오픈런 등) 시작일을 종료일로 본다. */
    public LocalDateTime endOrStart() {
        return endDate != null ? endDate : startDate;
    }

    /** 관리자가 소속을 정해 재계산이 공연명으로 다시 묶지 않는 공연. */
    public boolean isPinned() {
        return festivalGroupPinned && festivalGroupId != null;
    }

    public void assertMovableTo(Long targetGroupId) {
        if (targetGroupId.equals(festivalGroupId)) {
            throw new IllegalArgumentException("이미 해당 축제 카드에 속한 공연입니다. performanceId=" + id);
        }
    }
}
