package com.yeogong.demo.creator;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "내 공연 목록 조회 기준 — 진행중/진행예정/종료 여부로 구분한다. " +
        "오픈런도 마지막 시즌 종료일(end_date)로 판정한다.")
public enum CreatorPerformanceFilter {

    /** 진행중 — end_date가 아직 지나지 않은 공연(아직 시작 전인 공연도 포함) */
    ONGOING,

    /** 진행예정 — start_date가 아직 지나지 않은 공연. ONGOING의 부분집합 */
    UPCOMING,

    /** 진행중이지 않음 — end_date가 지난 공연 */
    ENDED
}
