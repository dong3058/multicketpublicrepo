package com.yeogong.demo.performance.overseas.batch;

import com.yeogong.demo.favorite.Favorite;
import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.favorite.repository.FavoriteRepository;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformanceGroup;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceGroupRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OverseaGroupCleanupTaskletTest {

    @Mock private OverseaPerformanceGroupRepository groupRepository;
    @Mock private FavoriteRepository favoriteRepository;

    private OverseaGroupCleanupTasklet tasklet() {
        return new OverseaGroupCleanupTasklet(groupRepository, favoriteRepository);
    }

    private static OverseaPerformanceGroup emptyGroup(long id, Long mergedInto) {
        OverseaPerformanceGroup g = OverseaPerformanceGroup.create("E:TM-" + id);
        ReflectionTestUtils.setField(g, "id", id);
        ReflectionTestUtils.setField(g, "mergedIntoGroupId", mergedInto);
        return g;
    }

    private static Favorite favorite(long memberId, long refId, boolean deleted) {
        Member member = mock(Member.class);
        lenient().when(member.getId()).thenReturn(memberId);
        Favorite f = Favorite.builder().member(member).refId(refId).performanceType(PerformanceType.OVERSEA).build();
        if (deleted) f.softDelete();
        return f;
    }

    @Test
    @DisplayName("빈 묶음의 찜은 옮겨간 묶음으로 넘기고 묶음은 지운다")
    void movesFavoriteAndDeletesGroup() throws Exception {
        OverseaPerformanceGroup legacy = emptyGroup(3L, 10L);
        Favorite favorite = favorite(1L, 3L, false);
        when(groupRepository.findEmptyGroups()).thenReturn(List.of(legacy));
        when(favoriteRepository.findAllByRefIdAndPerformanceType(3L, PerformanceType.OVERSEA)).thenReturn(List.of(favorite));
        when(favoriteRepository.findByMember_IdAndRefIdAndPerformanceType(1L, 10L, PerformanceType.OVERSEA))
                .thenReturn(Optional.empty());

        tasklet().execute(null, null);

        assertThat(favorite.getRefId()).isEqualTo(10L);
        verify(groupRepository).delete(legacy);
        verify(favoriteRepository, never()).delete(any());
    }

    @Test
    @DisplayName("같은 회원이 옮겨간 묶음을 지운 찜으로 갖고 있으면 그 찜을 살리고 옮겨오던 찜은 지운다")
    void duplicate_restoresTargetAndDropsMoving() throws Exception {
        OverseaPerformanceGroup legacy = emptyGroup(3L, 10L);
        Favorite moving = favorite(1L, 3L, false);
        Favorite onTarget = favorite(1L, 10L, true);
        when(groupRepository.findEmptyGroups()).thenReturn(List.of(legacy));
        when(favoriteRepository.findAllByRefIdAndPerformanceType(3L, PerformanceType.OVERSEA)).thenReturn(List.of(moving));
        when(favoriteRepository.findByMember_IdAndRefIdAndPerformanceType(1L, 10L, PerformanceType.OVERSEA))
                .thenReturn(Optional.of(onTarget));

        tasklet().execute(null, null);

        assertThat(onTarget.isDeleted()).isFalse();
        verify(favoriteRepository).delete(moving);
        verify(groupRepository).delete(legacy);
    }

    @Test
    @DisplayName("옮겨간 묶음도 이번에 비었으면 그 묶음이 옮겨간 곳까지 따라간다")
    void followsMergeChain() throws Exception {
        OverseaPerformanceGroup first = emptyGroup(3L, 4L);
        OverseaPerformanceGroup second = emptyGroup(4L, 10L);
        Favorite favorite = favorite(1L, 3L, false);
        when(groupRepository.findEmptyGroups()).thenReturn(List.of(first, second));
        when(favoriteRepository.findAllByRefIdAndPerformanceType(3L, PerformanceType.OVERSEA)).thenReturn(List.of(favorite));
        when(favoriteRepository.findAllByRefIdAndPerformanceType(4L, PerformanceType.OVERSEA)).thenReturn(List.of());
        when(favoriteRepository.findByMember_IdAndRefIdAndPerformanceType(1L, 10L, PerformanceType.OVERSEA))
                .thenReturn(Optional.empty());

        tasklet().execute(null, null);

        assertThat(favorite.getRefId()).isEqualTo(10L);
    }

    @Test
    @DisplayName("옮겨간 곳을 모르는 빈 묶음의 찜은 지운 찜으로 남긴다")
    void unknownTarget_softDeletesFavorite() throws Exception {
        OverseaPerformanceGroup orphan = emptyGroup(3L, null);
        Favorite favorite = favorite(1L, 3L, false);
        when(groupRepository.findEmptyGroups()).thenReturn(List.of(orphan));
        when(favoriteRepository.findAllByRefIdAndPerformanceType(3L, PerformanceType.OVERSEA)).thenReturn(List.of(favorite));

        tasklet().execute(null, null);

        assertThat(favorite.isDeleted()).isTrue();
        verify(favoriteRepository, never()).findByMember_IdAndRefIdAndPerformanceType(anyLong(), anyLong(), eq(PerformanceType.OVERSEA));
        verify(groupRepository).delete(orphan);
    }
}
