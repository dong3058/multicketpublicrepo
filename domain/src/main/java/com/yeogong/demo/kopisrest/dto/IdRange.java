package com.yeogong.demo.kopisrest.dto;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 파티셔닝용 ID 최솟값/최댓값 — order_id, performance_id 등 대상 테이블에 상관없이 재사용한다. */
@Getter
@NoArgsConstructor
@AllArgsConstructor
public class IdRange {
    private Long minId;
    private Long maxId;
}
