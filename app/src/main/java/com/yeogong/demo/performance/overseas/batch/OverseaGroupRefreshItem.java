package com.yeogong.demo.performance.overseas.batch;

import com.yeogong.demo.performance.overseas.domain.OverseaGroupSnapshot;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceGroupJdbcRepository.IdPair;

import java.util.List;

/**
 * 묶음 재계산 Processor가 묶음 하나에 대해 계산한 결과 — Writer가 청크 전체를 모아 JDBC로 일괄 저장한다.
 *
 * @param groupId     묶음 id
 * @param snapshot    다시 계산한 카드 값
 * @param assignments 이 묶음으로 새로 연결할 (회차 id → 묶음 id)
 * @param merges      회차를 내준 옛 묶음 표시 (옛 묶음 id → 이 묶음 id)
 */
public record OverseaGroupRefreshItem(long groupId, OverseaGroupSnapshot snapshot,
                                      List<IdPair> assignments, List<IdPair> merges) {
}
