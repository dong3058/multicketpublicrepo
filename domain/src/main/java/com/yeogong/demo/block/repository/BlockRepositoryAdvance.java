package com.yeogong.demo.block.repository;

import com.querydsl.core.BooleanBuilder;
import com.querydsl.core.Tuple;
import com.yeogong.demo.genre.CollectedGenrePolicy;
import com.yeogong.demo.block.dto.BlockCursorResponse;
import com.yeogong.demo.block.dto.BlockItemDto;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.jpa.JPAExpressions;
import com.querydsl.jpa.impl.JPAQueryFactory;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

import static com.yeogong.demo.block.QBlock.block;
import static com.yeogong.demo.performance.QPerformance.performance;

/** {@link com.yeogong.demo.favorite.FavoriteRepositoryAdvance}를 본떠 만든 차단 목록/제외 조회. */
@Repository
@RequiredArgsConstructor
public class BlockRepositoryAdvance {

    private static final int PAGE_SIZE = 10;

    private final JPAQueryFactory queryFactory;

    /** 내 차단 목록 — blockId 최신순 cursor 페이징. */
    @Transactional(readOnly = true)
    public BlockCursorResponse getMyBlocks(Long memberId, Long cursorId) {
        BooleanBuilder where = new BooleanBuilder()
                .and(block.member.id.eq(memberId))
                .and(block.deleted.isFalse())
                .and(performance.deleted.isFalse())
                .and(CollectedGenrePolicy.notHiddenKopis(performance));
        if (cursorId != null) {
            where.and(block.id.lt(cursorId));
        }

        List<Tuple> rows = queryFactory.select(block.id, performance)
                .from(block)
                .join(performance).on(block.performance.id.eq(performance.id))
                .where(where)
                .orderBy(block.id.desc())
                .limit(PAGE_SIZE + 1)
                .fetch();

        boolean hasNext = rows.size() > PAGE_SIZE;
        List<BlockItemDto> items = (hasNext ? rows.subList(0, PAGE_SIZE) : rows).stream()
                .map(t -> BlockItemDto.from(t.get(block.id), t.get(performance)))
                .toList();
        return new BlockCursorResponse(items, hasNext);
    }

    /**
     * 공연 목록/추천 조회에서 특정 회원이 차단한 공연을 제외하기 위한 상관 서브쿼리 —
     * {@code AdvancePerformanceRepository}의 buildFilter/getRecommendPerformance에서 사용한다.
     * memberId가 null(비로그인)이면 null을 반환하며, {@code BooleanBuilder.and(null)}은 무시되므로
     * 호출부에서 별도 null 체크 없이 바로 붙여도 안전하다.
     */
    public BooleanExpression notBlockedByMember(Long memberId) {
        if (memberId == null) {
            return null;
        }
        return JPAExpressions.selectOne()
                .from(block)
                .where(block.member.id.eq(memberId)
                        .and(block.performance.eq(performance))
                        .and(block.deleted.isFalse()))
                .notExists();
    }

    /** 회원 탈퇴 시 그 회원의 차단을 이미 soft-delete된 행까지 포함해 행째 지운다(member FK가 걸려 있다). */
    @Transactional
    public void deleteAllByMemberId(Long memberId) {
        queryFactory.delete(block)
                .where(block.member.id.eq(memberId))
                .execute();
    }

    @Transactional
    public void softDeleteAllByPerformanceId(Long performanceId) {
        queryFactory.update(block)
                .set(block.deleted, true)
                .where(block.performance.id.eq(performanceId).and(block.deleted.isFalse()))
                .execute();
    }
}
