package com.yeogong.demo.performance.festival.dto;

/** 공연중(시작일이 오늘이거나 지남) / 공연예정(시작일이 내일 이후). 종료된 공연은 목록에 나오지 않는다. */
public enum FestivalPerformanceStatus {
    ONGOING,
    UPCOMING
}
