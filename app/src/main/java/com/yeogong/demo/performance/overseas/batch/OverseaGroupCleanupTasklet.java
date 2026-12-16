package com.yeogong.demo.performance.overseas.batch;

import com.yeogong.demo.favorite.Favorite;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.favorite.repository.FavoriteRepository;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformanceGroup;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceGroupRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.core.StepContribution;
import org.springframework.batch.core.scope.context.ChunkContext;
import org.springframework.batch.core.step.tasklet.Tasklet;
import org.springframework.batch.repeat.RepeatStatus;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 묶음 재계산 파티션이 모두 끝난 뒤, 회차가 하나도 남지 않은 묶음을 정리한다. 즐겨찾기는 옮겨간 묶음
 * (merged_into_group_id)으로 넘기고 묶음을 지운다. 비는 묶음은 하루에 몇 개 안 되므로 파티션 없이 한 번에 처리한다.
 *
 * <ul>
 *   <li>같은 회원이 옮겨간 묶음도 이미 찜했으면 하나만 남긴다(uq_favorite_member_ref). 남는 쪽이 지워진 찜이고
 *       옮겨오는 쪽이 살아 있으면 남는 쪽을 되살린다.</li>
 *   <li>옮겨간 묶음도 이번에 비었으면 그 묶음이 옮겨간 곳까지 따라간다.</li>
 *   <li>옮겨간 곳을 모르는 묶음의 찜은 보이지 않게 지운다(soft delete).</li>
 * </ul>
 */
@Slf4j
@RequiredArgsConstructor
public class OverseaGroupCleanupTasklet implements Tasklet {

    private static final int MAX_MERGE_HOPS = 10;

    private final OverseaPerformanceGroupRepository groupRepository;
    private final FavoriteRepository favoriteRepository;

    @Override
    public RepeatStatus execute(StepContribution contribution, ChunkContext chunkContext) {
        List<OverseaPerformanceGroup> emptyGroups = groupRepository.findEmptyGroups();
        Map<Long, OverseaPerformanceGroup> emptyById = emptyGroups.stream()
                .collect(Collectors.toMap(OverseaPerformanceGroup::getId, Function.identity()));

        int moved = 0;
        int merged = 0;
        for (OverseaPerformanceGroup group : emptyGroups) {
            Long target = resolveTarget(group, emptyById);
            for (Favorite favorite : favoriteRepository.findAllByRefIdAndPerformanceType(group.getId(), PerformanceType.OVERSEA)) {
                if (target == null) {
                    favorite.softDelete();
                    continue;
                }
                Optional<Favorite> existing = favoriteRepository.findByMember_IdAndRefIdAndPerformanceType(
                        favorite.getMember().getId(), target, PerformanceType.OVERSEA);
                if (existing.isPresent()) {
                    if (existing.get().isDeleted() && !favorite.isDeleted()) existing.get().restore();
                    favoriteRepository.delete(favorite);
                    merged++;
                } else {
                    favorite.moveTo(target);
                    moved++;
                }
            }
            groupRepository.delete(group);
        }
        log.info("[OverseaGroupCleanup] 빈 묶음 {}개 삭제 — 즐겨찾기 이동 {}건, 중복 정리 {}건", emptyGroups.size(), moved, merged);
        return RepeatStatus.FINISHED;
    }

    private Long resolveTarget(OverseaPerformanceGroup group, Map<Long, OverseaPerformanceGroup> emptyById) {
        Long target = group.getMergedIntoGroupId();
        for (int hop = 0; target != null && emptyById.containsKey(target) && hop < MAX_MERGE_HOPS; hop++) {
            target = emptyById.get(target).getMergedIntoGroupId();
        }
        return target != null && emptyById.containsKey(target) ? null : target;
    }
}
