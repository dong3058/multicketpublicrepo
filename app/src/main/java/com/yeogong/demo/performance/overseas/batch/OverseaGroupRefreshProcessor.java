package com.yeogong.demo.performance.overseas.batch;

import com.yeogong.demo.performance.overseas.domain.OverseaGroupSnapshot;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformance;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceGroupJdbcRepository.IdPair;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.item.ItemProcessor;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * 묶음 하나(id, group_key)의 회차를 읽어 카드 값을 계산하고, 다른 묶음에 연결돼 있던 회차를 이 묶음으로 옮길 목록을
 * 만든다. 저장은 하지 않는다 — Writer({@link OverseaGroupRefreshWriter})가 청크 단위로 일괄 저장한다.
 *
 * <p>회차가 하나도 없는 묶음(회차가 모두 다른 묶음으로 옮겨간 묶음)은 null을 돌려 건너뛴다. 그 묶음의 즐겨찾기 이동과
 * 삭제는 모든 파티션이 끝난 뒤 정리 단계(OverseaGroupCleanupTasklet)가 한다.</p>
 */
@RequiredArgsConstructor
public class OverseaGroupRefreshProcessor implements ItemProcessor<OverseaGroupRef, OverseaGroupRefreshItem> {

    private final OverseaPerformanceRepository performanceRepository;
    private final LocalDate today;

    @Override
    public OverseaGroupRefreshItem process(OverseaGroupRef group) {
        List<OverseaPerformance> events = performanceRepository.findAllByGroupKey(group.groupKey());
        if (events.isEmpty()) return null;

        List<OverseaPerformance> moved = events.stream()
                .filter(e -> !Objects.equals(e.getGroupId(), group.id()))
                .toList();
        List<IdPair> assignments = moved.stream()
                .map(e -> new IdPair(e.getId(), group.id()))
                .toList();
        List<IdPair> merges = moved.stream()
                .map(OverseaPerformance::getGroupId)
                .filter(Objects::nonNull)
                .distinct()
                .map(oldGroupId -> new IdPair(oldGroupId, group.id()))
                .toList();

        return new OverseaGroupRefreshItem(group.id(), OverseaGroupSnapshot.of(events, today), assignments, merges);
    }
}
