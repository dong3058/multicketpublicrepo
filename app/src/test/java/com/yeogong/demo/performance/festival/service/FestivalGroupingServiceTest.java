package com.yeogong.demo.performance.festival.service;

import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.event.event.PerformanceDetailCacheEvictEvent;
import com.yeogong.demo.exception.ResourceNotFoundException;
import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.festival.adapter.FestivalGroupPersistenceAdapter;
import com.yeogong.demo.performance.festival.domain.FestivalGroup;
import com.yeogong.demo.performance.festival.domain.FestivalGroupKey;
import com.yeogong.demo.performance.festival.domain.FestivalName;
import com.yeogong.demo.performance.festival.dto.FestivalAdminCardPageResponse;
import com.yeogong.demo.performance.festival.dto.FestivalPerformanceGroupResponse;
import com.yeogong.demo.performance.festival.dto.FestivalPerformancePageResponse;
import com.yeogong.demo.performance.festival.dto.FestivalPerformanceResponse;
import com.yeogong.demo.performance.festival.dto.FestivalPerformanceStatus;
import com.yeogong.demo.performance.festival.repository.FestivalGroupQueryRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * 축제 묶음 재계산·관리자 합치기/숨기기·카드 안 공연 목록을 실제 Postgres로 검증한다. 각 테스트는 롤백된다.
 *
 * <p>재계산 검증은 2098~2099년 공연만 써서, 같은 DB에 있는 다른 축제 공연과 섞이지 않게 한다 — 재계산 대상은
 * "기준일 전년도 1월 1일 이후 시작" 공연이라 기준일을 2099년으로 주면 이 테스트의 공연만 남는다.
 * 운영에서는 배치·관리자 요청이 각자 트랜잭션이라, 단계 사이마다 {@link #reload()}로 영속성 컨텍스트를 비워
 * JDBC로 바꾼 값을 다시 읽게 한다.</p>
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, FestivalGroupQueryRepository.class, FestivalGroupPersistenceAdapter.class,
        FestivalGroupingService.class, FestivalGroupService.class, FestivalCardCacheService.class})
@ActiveProfiles("test")
class FestivalGroupingServiceTest {

    private static final LocalDate REGROUP_DAY = LocalDate.of(2099, 6, 1);

    @Autowired private FestivalGroupingService festivalGroupingService;
    @Autowired private FestivalGroupService festivalGroupService;
    @Autowired private FestivalGroupQueryRepository festivalGroupQueryRepository;
    @Autowired private TestEntityManager em;
    @Autowired private JdbcTemplate jdbcTemplate;

    // 캐시 무효화 outbox 적재는 이 테스트 대상이 아니다(ObjectMapper·outbox 저장소까지 띄우지 않으려고 mock으로 둔다).
    @MockitoBean private OutboxEventPublisher outboxEventPublisher;

    private GenreEntity festivalGenre;
    private int seq;

    @BeforeEach
    void setUp() {
        festivalGenre = em.getEntityManager()
                .createQuery("select g from GenreEntity g where g.genreType = :type", GenreEntity.class)
                .setParameter("type", GenreType.FESTIVAL)
                .getResultStream()
                .findFirst()
                .orElseGet(() -> em.persist(GenreEntity.of(GenreType.FESTIVAL)));
    }

    @Test
    @DisplayName("같은 축제명·같은 연도면 띄어쓰기가 달라도 한 카드, 연도가 다르거나 축제명이 없으면 따로 묶는다")
    void regroup_groupsBySameNameAndYear() {
        Performance a = saveFestival("제3회 엠티테스트연극제, 작품A", at(2099, 5, 1), at(2099, 5, 3), "poster-a");
        Performance b = saveFestival("제3회 엠티테스트 연극제: 작품B", at(2099, 5, 10), at(2099, 5, 12), "poster-b");
        Performance lastYear = saveFestival("엠티테스트연극제, 작품C", at(2098, 11, 1), at(2098, 11, 2), "poster-c");
        Performance noName = saveFestival("엠티테스트 단독공연", at(2099, 5, 1), at(2099, 5, 2), "poster-d");

        festivalGroupingService.regroup(REGROUP_DAY);
        reload();

        Long groupId = groupIdOf(a);
        assertThat(groupIdOf(b)).isEqualTo(groupId);
        assertThat(groupIdOf(lastYear)).isNotEqualTo(groupId);
        assertThat(groupIdOf(noName)).isNotIn(groupId, groupIdOf(lastYear));

        FestivalGroup group = group(groupId);
        assertThat(group.getGroupKey()).isEqualTo("엠티테스트연극제_2099");
        assertThat(group.label()).isEqualTo("제3회 엠티테스트 연극제");
        assertThat(group.getPerformanceCount()).isEqualTo(2);
        assertThat(group.getStartDate()).isEqualTo(at(2099, 5, 1));
        assertThat(group.getEndDate()).isEqualTo(at(2099, 5, 12));
        // 대표 포스터는 종료일이 가장 늦은 공연(b, 5/12 종료)의 것
        assertThat(group.getPosterUrl()).isEqualTo("poster-b");
        assertThat(group.getRepresentativePerformanceId()).isEqualTo(b.getId());

        FestivalGroup single = group(groupIdOf(noName));
        assertThat(single.getGroupKey()).isEqualTo("P:" + noName.getId());
        assertThat(single.getPerformanceCount()).isEqualTo(1);
        assertThat(single.getRepresentativePerformanceId()).isEqualTo(noName.getId());
    }

    @Test
    @DisplayName("합치기는 공연 소속만 옮겨 재계산 뒤에도 유지되고, 이후 경로 카드 키로 새로 들어온 공연은 경로 카드에 붙는다")
    void merge_movesPerformancesAndSurvivesRegroup() {
        Performance a = saveFestival("제3회 엠티테스트연극제, 작품A", at(2099, 5, 1), at(2099, 5, 3), "poster-a");
        Performance other = saveFestival("제3회 엠티테스트국제연극제, 작품B", at(2099, 4, 20), at(2099, 4, 21), "poster-b");
        festivalGroupingService.regroup(REGROUP_DAY);
        reload();
        Long targetId = groupIdOf(a);
        Long sourceId = groupIdOf(other);

        festivalGroupService.merge(sourceId, targetId);
        reload();

        // 옮긴 공연만 소속이 고정된다. 원래 대상 카드에 있던 공연은 그대로다.
        assertThat(groupIdOf(other)).isEqualTo(targetId);
        assertThat(pinnedOf(other)).isTrue();
        assertThat(pinnedOf(a)).isFalse();
        assertThat(group(sourceId).getPerformanceCount()).isZero();
        assertThat(group(targetId).getPerformanceCount()).isEqualTo(2);

        Performance newcomer = saveFestival("제3회 엠티테스트국제연극제, 작품C", at(2099, 4, 25), at(2099, 4, 26), "poster-c");
        festivalGroupingService.regroup(REGROUP_DAY);
        reload();

        assertThat(groupIdOf(other)).isEqualTo(targetId);
        assertThat(groupIdOf(newcomer)).isEqualTo(sourceId);
        FestivalGroup target = group(targetId);
        assertThat(target.getPerformanceCount()).isEqualTo(2);
        assertThat(target.getStartDate()).isEqualTo(at(2099, 4, 20));
        // 합쳐 들어온 공연(4/21 종료)보다 원래 공연(a, 5/3 종료)이 늦게 끝나므로 포스터는 그대로 a의 것
        assertThat(target.getPosterUrl()).isEqualTo("poster-a");
        assertThat(group(sourceId).getPerformanceCount()).isEqualTo(1);

        assertThatThrownBy(() -> festivalGroupService.merge(targetId, targetId))
                .isInstanceOf(IllegalArgumentException.class);

        // 카드 합침 기록이 없으므로 이미 한 번 합친 경로 카드도 다시 합칠 수 있다.
        festivalGroupService.merge(sourceId, targetId);
        reload();
        assertThat(groupIdOf(newcomer)).isEqualTo(targetId);
        assertThat(group(targetId).getPerformanceCount()).isEqualTo(3);
        assertThat(group(sourceId).getPerformanceCount()).isZero();
    }

    @Test
    @DisplayName("A를 B로, B를 C로 합치면 공연은 모두 C로 가고, 비워진 A·B 카드는 빈 목록을 내려주며 C를 A로 다시 합칠 수 있다")
    void chainedMerge_movesAllPerformancesToFinalGroup() {
        LocalDateTime today = LocalDate.now().atStartOfDay();
        Performance a = saveFestival("엠티테스트에이축제, 작품A", today.plusDays(1), today.plusDays(2), "pa");
        Performance b = saveFestival("엠티테스트비축제, 작품B", today.plusDays(3), today.plusDays(4), "pb");
        Performance c = saveFestival("엠티테스트씨축제, 작품C", today.plusDays(5), today.plusDays(6), "pc");
        LocalDate regroupDay = today.toLocalDate();
        festivalGroupingService.regroup(regroupDay);
        reload();
        Long groupA = groupIdOf(a);
        Long groupB = groupIdOf(b);
        Long groupC = groupIdOf(c);

        festivalGroupService.merge(groupA, groupB);
        reload();
        festivalGroupService.merge(groupB, groupC);
        reload();

        assertThat(List.of(groupIdOf(a), groupIdOf(b), groupIdOf(c))).containsOnly(groupC);
        assertThat(group(groupC).getPerformanceCount()).isEqualTo(3);
        assertThat(festivalGroupService.getPerformances(groupC, null, null, 50).items())
                .extracting(FestivalPerformanceResponse::performanceId)
                .containsExactly(a.getId(), b.getId(), c.getId());
        for (Long oldId : List.of(groupA, groupB)) {
            assertThat(festivalGroupService.getPerformances(oldId, null, null, 50).items()).isEmpty();
        }

        festivalGroupingService.regroup(regroupDay);
        reload();

        assertThat(List.of(groupIdOf(a), groupIdOf(b), groupIdOf(c))).containsOnly(groupC);
        assertThat(group(groupC).getPerformanceCount()).isEqualTo(3);
        assertThat(group(groupA).getPerformanceCount()).isZero();
        assertThat(group(groupB).getPerformanceCount()).isZero();

        festivalGroupService.merge(groupC, groupA);
        reload();
        assertThat(List.of(groupIdOf(a), groupIdOf(b), groupIdOf(c))).containsOnly(groupA);
        assertThat(group(groupA).getPerformanceCount()).isEqualTo(3);
        assertThat(group(groupC).getPerformanceCount()).isZero();
    }

    @Test
    @DisplayName("공연 한 편을 다른 카드로 옮기면 두 카드 값이 다시 계산되고, 재계산 뒤에도 유지되며, 원래 카드로 다시 옮겨 되돌릴 수 있다")
    void movePerformance_thenRollback_survivesRegroup() {
        Performance a = saveFestival("제3회 엠티테스트연극제, 작품A", at(2099, 5, 1), at(2099, 5, 3), "poster-a");
        Performance b = saveFestival("제3회 엠티테스트연극제, 작품B", at(2099, 5, 10), at(2099, 5, 12), "poster-b");
        Performance c = saveFestival("엠티테스트비연극제, 작품C", at(2099, 4, 1), at(2099, 4, 2), "poster-c");
        festivalGroupingService.regroup(REGROUP_DAY);
        reload();
        Long groupAB = groupIdOf(a);
        Long groupC = groupIdOf(c);

        FestivalPerformanceGroupResponse moved = festivalGroupService.movePerformance(b.getId(), groupC);
        reload();

        assertThat(moved).isEqualTo(new FestivalPerformanceGroupResponse(b.getId(), groupC, "엠티테스트비연극제, 작품B"));
        assertThat(groupIdOf(b)).isEqualTo(groupC);
        assertThat(pinnedOf(b)).isTrue();
        assertThat(group(groupAB).getPerformanceCount()).isEqualTo(1);
        assertThat(group(groupAB).getEndDate()).isEqualTo(at(2099, 5, 3));
        assertThat(group(groupC).getPerformanceCount()).isEqualTo(2);
        assertThat(group(groupC).getEndDate()).isEqualTo(at(2099, 5, 12));
        assertThat(group(groupC).getPosterUrl()).isEqualTo("poster-b");

        assertThatThrownBy(() -> festivalGroupService.movePerformance(b.getId(), groupC))
                .isInstanceOf(IllegalArgumentException.class);

        festivalGroupingService.regroup(REGROUP_DAY);
        reload();
        assertThat(groupIdOf(b)).isEqualTo(groupC);
        assertThat(group(groupAB).getPerformanceCount()).isEqualTo(1);
        assertThat(group(groupC).getPerformanceCount()).isEqualTo(2);

        FestivalPerformanceGroupResponse movedBack = festivalGroupService.movePerformance(b.getId(), groupAB);
        reload();

        assertThat(movedBack).isEqualTo(new FestivalPerformanceGroupResponse(b.getId(), groupAB, "제3회 엠티테스트연극제, 작품B"));
        assertThat(groupIdOf(b)).isEqualTo(groupAB);
        assertThat(pinnedOf(b)).isTrue();
        assertThat(group(groupAB).getPerformanceCount()).isEqualTo(2);
        assertThat(group(groupC).getPerformanceCount()).isEqualTo(1);

        festivalGroupingService.regroup(REGROUP_DAY);
        reload();
        assertThat(groupIdOf(b)).isEqualTo(groupAB);
        assertThat(group(groupAB).getPerformanceCount()).isEqualTo(2);
        assertThat(group(groupC).getPerformanceCount()).isEqualTo(1);
    }

    @Test
    @DisplayName("공연을 옮기면 DB 공연명이 옮긴 카드의 축제명·회차로 바뀌고, 공연 상세 캐시 무효화 outbox를 남기며, 재계산 뒤 카드 이름과 맞는다")
    void movePerformance_retitlesAndEvictsDetailCache() {
        Performance a = saveFestival("제3회 엠티테스트연극제, 작품A", at(2099, 5, 1), at(2099, 5, 3), "poster-a");
        Performance c = saveFestival("제7회 엠티테스트비연극제, 작품C", at(2099, 4, 1), at(2099, 4, 2), "poster-c");
        festivalGroupingService.regroup(REGROUP_DAY);
        reload();
        Long groupC = groupIdOf(c);

        FestivalPerformanceGroupResponse moved = festivalGroupService.movePerformance(a.getId(), groupC);
        reload();

        assertThat(moved).isEqualTo(new FestivalPerformanceGroupResponse(a.getId(), groupC, "제7회 엠티테스트비연극제, 작품A"));
        assertThat(titleOf(a)).isEqualTo("제7회 엠티테스트비연극제, 작품A");
        ArgumentCaptor<PerformanceDetailCacheEvictEvent> captor = ArgumentCaptor.forClass(PerformanceDetailCacheEvictEvent.class);
        verify(outboxEventPublisher).publish(eq(OutboxEventType.PERFORMANCE_DETAIL_CACHE_EVICT), captor.capture());
        assertThat(captor.getValue()).usingRecursiveComparison().isEqualTo(new PerformanceDetailCacheEvictEvent(a.getId()));

        festivalGroupingService.regroup(REGROUP_DAY);
        reload();
        FestivalGroup target = group(groupC);
        assertThat(groupIdOf(a)).isEqualTo(groupC);
        assertThat(target.getPerformanceCount()).isEqualTo(2);
        assertThat(target.label()).isEqualTo("제7회 엠티테스트비연극제");
        assertThat(FestivalGroupKey.of(FestivalName.from(titleOf(a)).orElseThrow(), 2099)).isEqualTo(target.getGroupKey());
    }

    @Test
    @DisplayName("카드 이름이 묶음 키와 다른 카드(혼자 묶인 카드, 이름 없는 수동 카드)로 옮기면 공연명을 그대로 둔다")
    void movePerformance_keepsTitleWhenCardNameDiffersFromKey() {
        Performance a = saveFestival("제3회 엠티테스트연극제, 작품A", at(2099, 5, 1), at(2099, 5, 3), "poster-a");
        Performance single = saveFestival("엠티테스트 단독공연", at(2099, 5, 1), at(2099, 5, 2), "poster-s");
        festivalGroupingService.regroup(REGROUP_DAY);
        reload();
        Long singleGroup = groupIdOf(single);
        FestivalGroup manual = em.persistAndFlush(FestivalGroup.create("엠티테스트수동묶음_2099", 2099));
        reload();

        FestivalPerformanceGroupResponse toSingle = festivalGroupService.movePerformance(a.getId(), singleGroup);
        reload();
        assertThat(toSingle.title()).isEqualTo("제3회 엠티테스트연극제, 작품A");
        assertThat(titleOf(a)).isEqualTo("제3회 엠티테스트연극제, 작품A");
        assertThat(groupIdOf(a)).isEqualTo(singleGroup);

        FestivalPerformanceGroupResponse toManual = festivalGroupService.movePerformance(a.getId(), manual.getId());
        reload();
        assertThat(toManual.title()).isEqualTo("제3회 엠티테스트연극제, 작품A");
        assertThat(titleOf(a)).isEqualTo("제3회 엠티테스트연극제, 작품A");
        assertThat(groupIdOf(a)).isEqualTo(manual.getId());
    }

    @Test
    @DisplayName("바꾼 공연명이 255자를 넘으면 IllegalArgumentException으로 막고 소속·공연명·고정 여부를 바꾸지 않는다")
    void movePerformance_rejectsTooLongTitle() {
        // "제3회 엠티테스트연극제, " 14자 + 241자 = 255자. 옮길 카드 축제명이 한 글자 길어 256자가 된다.
        String longTitle = "제3회 엠티테스트연극제, " + "가".repeat(241);
        Performance a = saveFestival(longTitle, at(2099, 5, 1), at(2099, 5, 3), "poster-a");
        Performance c = saveFestival("제3회 엠티테스트비연극제, 작품C", at(2099, 4, 1), at(2099, 4, 2), "poster-c");
        festivalGroupingService.regroup(REGROUP_DAY);
        reload();
        Long groupA = groupIdOf(a);
        Long groupC = groupIdOf(c);

        assertThatThrownBy(() -> festivalGroupService.movePerformance(a.getId(), groupC))
                .isInstanceOf(IllegalArgumentException.class);
        reload();

        assertThat(groupIdOf(a)).isEqualTo(groupA);
        assertThat(titleOf(a)).isEqualTo(longTitle);
        assertThat(pinnedOf(a)).isFalse();
        verify(outboxEventPublisher, never()).publish(eq(OutboxEventType.PERFORMANCE_DETAIL_CACHE_EVICT), any());
    }

    @Test
    @DisplayName("없는 공연·없는 카드로 소속을 바꾸면 404로 막는다")
    void movePerformance_notFound() {
        Performance a = saveFestival("제3회 엠티테스트연극제, 작품A", at(2099, 5, 1), at(2099, 5, 3), "poster-a");
        festivalGroupingService.regroup(REGROUP_DAY);
        reload();
        Long groupId = groupIdOf(a);

        assertThatThrownBy(() -> festivalGroupService.movePerformance(-1L, groupId))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> festivalGroupService.movePerformance(a.getId(), -1L))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("합치기는 옮기는 공연명을 target 카드의 축제명·회차로 바꾸고, 공연명이 바뀐 공연에만 공연 상세 캐시 무효화 outbox를 남긴다")
    void merge_retitlesMovedPerformancesAndEvictsOnlyChanged() {
        Performance a = saveFestival("제3회 엠티테스트연극제, 작품A", at(2099, 5, 1), at(2099, 5, 3), "poster-a");
        Performance b = saveFestival("제3회 엠티테스트연극제, 작품B", at(2099, 5, 4), at(2099, 5, 5), "poster-b");
        Performance c = saveFestival("제7회 엠티테스트비연극제, 작품C", at(2099, 4, 1), at(2099, 4, 2), "poster-c");
        // 이미 target 카드 이름으로 된 공연 — source 카드로 소속만 옮겨 둔다. 합치기에서 공연명이 그대로여야 한다.
        Performance d = saveFestival("제7회 엠티테스트비연극제, 작품D", at(2099, 4, 3), at(2099, 4, 4), "poster-d");
        festivalGroupingService.regroup(REGROUP_DAY);
        reload();
        Long sourceId = groupIdOf(a);
        Long targetId = groupIdOf(c);
        jdbcTemplate.update("UPDATE performance SET festival_group_id = ?, festival_group_pinned = TRUE WHERE id = ?",
                sourceId, d.getId());
        reload();

        festivalGroupService.merge(sourceId, targetId);
        reload();

        assertThat(titleOf(a)).isEqualTo("제7회 엠티테스트비연극제, 작품A");
        assertThat(titleOf(b)).isEqualTo("제7회 엠티테스트비연극제, 작품B");
        assertThat(titleOf(c)).isEqualTo("제7회 엠티테스트비연극제, 작품C");
        assertThat(titleOf(d)).isEqualTo("제7회 엠티테스트비연극제, 작품D");
        assertThat(List.of(groupIdOf(a), groupIdOf(b), groupIdOf(c), groupIdOf(d))).containsOnly(targetId);
        assertThat(group(targetId).getPerformanceCount()).isEqualTo(4);
        assertThat(group(sourceId).getPerformanceCount()).isZero();

        ArgumentCaptor<PerformanceDetailCacheEvictEvent> captor = ArgumentCaptor.forClass(PerformanceDetailCacheEvictEvent.class);
        verify(outboxEventPublisher, times(2)).publish(eq(OutboxEventType.PERFORMANCE_DETAIL_CACHE_EVICT), captor.capture());
        assertThat(captor.getAllValues())
                .usingRecursiveFieldByFieldElementComparator()
                .containsExactlyInAnyOrder(new PerformanceDetailCacheEvictEvent(a.getId()),
                        new PerformanceDetailCacheEvictEvent(b.getId()));

        // 바꾼 공연명이 target 묶음 키와 맞아 재계산 뒤에도 target 카드 이름과 어긋나지 않는다.
        festivalGroupingService.regroup(REGROUP_DAY);
        reload();
        FestivalGroup target = group(targetId);
        assertThat(target.getPerformanceCount()).isEqualTo(4);
        assertThat(target.label()).isEqualTo("제7회 엠티테스트비연극제");
        assertThat(FestivalGroupKey.of(FestivalName.from(titleOf(a)).orElseThrow(), 2099)).isEqualTo(target.getGroupKey());
    }

    @Test
    @DisplayName("카드 이름이 묶음 키와 다른 카드(혼자 묶인 카드)로 합치면 공연명을 그대로 두고 공연 상세 캐시 무효화 outbox를 남기지 않는다")
    void merge_keepsTitleWhenTargetNameDiffersFromKey() {
        Performance a = saveFestival("제3회 엠티테스트연극제, 작품A", at(2099, 5, 1), at(2099, 5, 3), "poster-a");
        Performance single = saveFestival("엠티테스트 단독공연", at(2099, 5, 1), at(2099, 5, 2), "poster-s");
        festivalGroupingService.regroup(REGROUP_DAY);
        reload();
        Long sourceId = groupIdOf(a);
        Long singleGroup = groupIdOf(single);

        festivalGroupService.merge(sourceId, singleGroup);
        reload();

        assertThat(groupIdOf(a)).isEqualTo(singleGroup);
        assertThat(titleOf(a)).isEqualTo("제3회 엠티테스트연극제, 작품A");
        assertThat(titleOf(single)).isEqualTo("엠티테스트 단독공연");
        verify(outboxEventPublisher, never()).publish(eq(OutboxEventType.PERFORMANCE_DETAIL_CACHE_EVICT), any());
    }

    @Test
    @DisplayName("합치기에서 바꾼 공연명이 255자를 넘으면 IllegalArgumentException으로 막고 소속·공연명·고정 여부를 바꾸지 않는다")
    void merge_rejectsTooLongTitle() {
        // "제3회 엠티테스트연극제, " 14자 + 241자 = 255자. target 카드 축제명이 한 글자 길어 256자가 된다.
        String longTitle = "제3회 엠티테스트연극제, " + "가".repeat(241);
        Performance a = saveFestival(longTitle, at(2099, 5, 1), at(2099, 5, 3), "poster-a");
        Performance b = saveFestival("제3회 엠티테스트연극제, 작품B", at(2099, 5, 4), at(2099, 5, 5), "poster-b");
        Performance c = saveFestival("제3회 엠티테스트비연극제, 작품C", at(2099, 4, 1), at(2099, 4, 2), "poster-c");
        festivalGroupingService.regroup(REGROUP_DAY);
        reload();
        Long sourceId = groupIdOf(a);
        Long targetId = groupIdOf(c);

        assertThatThrownBy(() -> festivalGroupService.merge(sourceId, targetId))
                .isInstanceOf(IllegalArgumentException.class);
        reload();

        assertThat(groupIdOf(a)).isEqualTo(sourceId);
        assertThat(groupIdOf(b)).isEqualTo(sourceId);
        assertThat(titleOf(a)).isEqualTo(longTitle);
        assertThat(titleOf(b)).isEqualTo("제3회 엠티테스트연극제, 작품B");
        assertThat(pinnedOf(a)).isFalse();
        assertThat(pinnedOf(b)).isFalse();
        verify(outboxEventPublisher, never()).publish(eq(OutboxEventType.PERFORMANCE_DETAIL_CACHE_EVICT), any());
    }

    @Test
    @DisplayName("합치기 쿼리는 아직 원래 카드에 있는 공연의 공연명만 바꾸고, 다른 카드로 옮겨 간 공연의 공연명·소속은 건드리지 않는다")
    void moveGroupPerformances_retitlesOnlyPerformancesStillInSource() {
        Performance a = saveFestival("제3회 엠티테스트연극제, 작품A", at(2099, 5, 1), at(2099, 5, 3), "poster-a");
        Performance c = saveFestival("엠티테스트비연극제, 작품C", at(2099, 4, 1), at(2099, 4, 2), "poster-c");
        festivalGroupingService.regroup(REGROUP_DAY);
        reload();
        Long groupA = groupIdOf(a);
        Long groupC = groupIdOf(c);

        int moved = festivalGroupQueryRepository.moveGroupPerformances(groupA, groupC,
                Map.of(a.getId(), "엠티테스트비연극제, 작품A", c.getId(), "덮어쓰면 안 되는 이름"));

        assertThat(moved).isEqualTo(1);
        assertThat(groupIdOf(a)).isEqualTo(groupC);
        assertThat(titleOf(a)).isEqualTo("엠티테스트비연극제, 작품A");
        assertThat(pinnedOf(a)).isTrue();
        assertThat(groupIdOf(c)).isEqualTo(groupC);
        assertThat(titleOf(c)).isEqualTo("엠티테스트비연극제, 작품C");
        assertThat(pinnedOf(c)).isFalse();

        // 바꿀 공연명이 없으면 소속만 옮긴다.
        assertThat(festivalGroupQueryRepository.moveGroupPerformances(groupC, groupA, Map.of())).isEqualTo(2);
        assertThat(List.of(groupIdOf(a), groupIdOf(c))).containsOnly(groupA);
        assertThat(titleOf(a)).isEqualTo("엠티테스트비연극제, 작품A");
        assertThat(titleOf(c)).isEqualTo("엠티테스트비연극제, 작품C");
    }

    @Test
    @DisplayName("소속을 정한 공연만 있는 카드도 재계산이 찾아 카드 값을 유지하고, 비워진 원래 카드는 공연 0으로 비운다")
    void regroup_keepsPinnedOnlyGroup() {
        Performance a = saveFestival("엠티테스트단독연극제, 작품A", at(2099, 5, 1), at(2099, 5, 3), "poster-a");
        festivalGroupingService.regroup(REGROUP_DAY);
        reload();
        Long originalGroup = groupIdOf(a);
        FestivalGroup manual = em.persistAndFlush(FestivalGroup.create("엠티테스트수동묶음_2099", 2099));
        reload();

        festivalGroupService.movePerformance(a.getId(), manual.getId());
        reload();
        festivalGroupingService.regroup(REGROUP_DAY);
        reload();

        assertThat(groupIdOf(a)).isEqualTo(manual.getId());
        FestivalGroup kept = group(manual.getId());
        assertThat(kept.getPerformanceCount()).isEqualTo(1);
        assertThat(kept.getPosterUrl()).isEqualTo("poster-a");
        assertThat(kept.getRepresentativePerformanceId()).isEqualTo(a.getId());
        assertThat(group(originalGroup).getPerformanceCount()).isZero();
    }

    @Test
    @DisplayName("소속 변경 쿼리는 읽은 소속과 지금 소속이 다르면 0을 돌려주고, 재계산 일괄 갱신은 소속을 정한 공연을 건너뛴다")
    void queryGuards_skipChangedOrPinnedPerformances() {
        Performance a = saveFestival("제3회 엠티테스트연극제, 작품A", at(2099, 5, 1), at(2099, 5, 3), "poster-a");
        Performance c = saveFestival("엠티테스트비연극제, 작품C", at(2099, 4, 1), at(2099, 4, 2), "poster-c");
        festivalGroupingService.regroup(REGROUP_DAY);
        reload();
        Long groupA = groupIdOf(a);
        Long groupC = groupIdOf(c);

        assertThat(festivalGroupQueryRepository.movePerformance(a.getId(), groupC, groupC, "제3회 엠티테스트연극제, 작품A")).isZero();
        assertThat(groupIdOf(a)).isEqualTo(groupA);
        assertThat(pinnedOf(a)).isFalse();

        assertThat(festivalGroupQueryRepository.movePerformance(a.getId(), groupA, groupC, "제3회 엠티테스트연극제, 작품A")).isEqualTo(1);
        assertThat(groupIdOf(a)).isEqualTo(groupC);

        festivalGroupQueryRepository.updateFestivalGroupIds(Map.of(a.getId(), groupA, c.getId(), groupA));
        assertThat(groupIdOf(a)).isEqualTo(groupC);
        assertThat(groupIdOf(c)).isEqualTo(groupA);
    }

    @Test
    @DisplayName("숨긴 카드는 사용자 목록에서 빠지고 재계산 뒤에도 숨김이 유지된다")
    void hidden_excludedAndSurvivesRegroup() {
        Performance a = saveFestival("제3회 엠티테스트연극제, 작품A", at(2099, 5, 1), at(2099, 5, 3), "poster-a");
        saveFestival("제3회 엠티테스트연극제, 작품B", at(2099, 5, 4), at(2099, 5, 5), "poster-b");
        festivalGroupingService.regroup(REGROUP_DAY);
        reload();
        Long groupId = groupIdOf(a);

        // 노출 기준일은 축제 기간 안이어야 한다 — 마지막 종료일(5/5)이 지난 날로 보면 숨김과 무관하게 빠진다.
        LocalDate festivalDay = LocalDate.of(2099, 5, 1);
        assertThat(festivalGroupQueryRepository.findVisibleGroups(festivalDay))
                .extracting(FestivalGroup::getId)
                .contains(groupId);

        festivalGroupService.updateHidden(groupId, true);
        reload();
        festivalGroupingService.regroup(REGROUP_DAY);
        reload();

        assertThat(festivalGroupQueryRepository.findVisibleGroups(festivalDay))
                .extracting(FestivalGroup::getId)
                .doesNotContain(groupId);
        assertThatThrownBy(() -> festivalGroupService.getPerformances(groupId, null, null, 50))
                .isInstanceOf(ResourceNotFoundException.class);

        festivalGroupService.updateHidden(groupId, false);
        reload();
        assertThat(festivalGroupQueryRepository.findVisibleGroups(festivalDay))
                .extracting(FestivalGroup::getId)
                .contains(groupId);
    }

    @Test
    @DisplayName("카드 안 공연은 종료된 공연을 빼고 공연중 → 공연예정 순(각각 시작일 순)으로 커서 페이지를 내려준다")
    void groupPerformances_ongoingThenUpcoming_byCursor() {
        LocalDateTime today = LocalDate.now().atStartOfDay();
        Performance ongoing = saveFestival("엠티테스트연극제, 공연중", today.minusDays(2), today.plusDays(2), "p1");
        Performance upcomingLater = saveFestival("엠티테스트연극제, 예정2", today.plusDays(3), today.plusDays(4), "p2");
        Performance upcomingSooner = saveFestival("엠티테스트연극제, 예정1", today.plusDays(1), today.plusDays(1), "p3");
        Performance ended = saveFestival("엠티테스트연극제, 종료", today.minusDays(5), today.minusDays(1), "p4");
        FestivalGroup group = em.persistAndFlush(FestivalGroup.create("엠티테스트수동묶음", today.getYear()));
        for (Performance p : List.of(ongoing, upcomingLater, upcomingSooner, ended)) {
            jdbcTemplate.update("UPDATE performance SET festival_group_id = ? WHERE id = ?", group.getId(), p.getId());
        }
        reload();

        FestivalPerformancePageResponse first = festivalGroupService.getPerformances(group.getId(), null, null, 2);
        FestivalPerformancePageResponse second = festivalGroupService.getPerformances(group.getId(),
                first.nextCursorStartAt(), first.nextCursorId(), 2);

        assertThat(first.items()).extracting(FestivalPerformanceResponse::performanceId)
                .containsExactly(ongoing.getId(), upcomingSooner.getId());
        assertThat(first.items()).extracting(FestivalPerformanceResponse::status)
                .containsExactly(FestivalPerformanceStatus.ONGOING, FestivalPerformanceStatus.UPCOMING);
        assertThat(first.hasNext()).isTrue();
        assertThat(first.nextCursorId()).isEqualTo(upcomingSooner.getId());
        assertThat(second.items()).extracting(FestivalPerformanceResponse::performanceId)
                .containsExactly(upcomingLater.getId());
        assertThat(second.hasNext()).isFalse();
        assertThat(second.nextCursorId()).isNull();

        assertThatThrownBy(() -> festivalGroupService.getPerformances(group.getId(), null, upcomingSooner.getId(), 2))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("관리자 목록은 숨긴 카드를 포함해 id 내림차순 커서 페이지로 내려준다")
    void adminCards_byCursor() {
        Performance a = saveFestival("엠티테스트에이연극제, 작품", at(2099, 5, 1), at(2099, 5, 2), "pa");
        Performance b = saveFestival("엠티테스트비연극제, 작품", at(2099, 5, 1), at(2099, 5, 2), "pb");
        Performance c = saveFestival("엠티테스트씨연극제, 작품", at(2099, 5, 1), at(2099, 5, 2), "pc");
        festivalGroupingService.regroup(REGROUP_DAY);
        reload();
        festivalGroupService.updateHidden(groupIdOf(b), true);
        reload();
        List<Long> ours = List.of(groupIdOf(a), groupIdOf(b), groupIdOf(c));

        List<Long> seen = new ArrayList<>();
        Long cursor = null;
        FestivalAdminCardPageResponse page;
        do {
            page = festivalGroupService.getAdminCards(cursor, 2);
            assertThat(page.items()).hasSizeLessThanOrEqualTo(2);
            page.items().forEach(item -> seen.add(item.groupId()));
            cursor = page.nextCursorId();
        } while (page.hasNext());

        assertThat(seen).containsAll(ours);
        assertThat(seen).isSortedAccordingTo(Comparator.reverseOrder());
        assertThat(seen).doesNotHaveDuplicates();
    }

    private Performance saveFestival(String title, LocalDateTime start, LocalDateTime end, String poster) {
        Performance performance = Performance.builder()
                .kopisId("FT-" + System.nanoTime() + "-" + (seq++))
                .title(title)
                .venue_name("테스트 극장")
                .start_date(start)
                .end_date(end)
                .area("서울특별시")
                .isOpenRun(false)
                .posterUrl(poster)
                .build();
        performance.replaceGenres(List.of(festivalGenre));
        return em.persistAndFlush(performance);
    }

    private void reload() {
        em.flush();
        em.clear();
    }

    private FestivalGroup group(Long id) {
        return em.find(FestivalGroup.class, id);
    }

    private Long groupIdOf(Performance performance) {
        return jdbcTemplate.queryForObject("SELECT festival_group_id FROM performance WHERE id = ?",
                Long.class, performance.getId());
    }

    private String titleOf(Performance performance) {
        return jdbcTemplate.queryForObject("SELECT title FROM performance WHERE id = ?",
                String.class, performance.getId());
    }

    private boolean pinnedOf(Performance performance) {
        return Boolean.TRUE.equals(jdbcTemplate.queryForObject(
                "SELECT festival_group_pinned FROM performance WHERE id = ?", Boolean.class, performance.getId()));
    }

    private static LocalDateTime at(int year, int month, int day) {
        return LocalDateTime.of(year, month, day, 0, 0);
    }
}
