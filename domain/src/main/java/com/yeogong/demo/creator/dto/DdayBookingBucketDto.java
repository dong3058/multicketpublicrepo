package com.yeogong.demo.creator.dto;

import lombok.Getter;

// v1 전용(api-versioning 스킬 참고) — v2는 구간 묶음 없이 DdayBookingCountDto(dday, count)를 쓴다(#154).
@Getter
public class DdayBookingBucketDto {

    private final String label;
    private final Long count;

    public DdayBookingBucketDto(String label, Long count) {
        this.label = label;
        this.count = count;
    }
}
