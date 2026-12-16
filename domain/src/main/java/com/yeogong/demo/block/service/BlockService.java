package com.yeogong.demo.block.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.block.Block;
import com.yeogong.demo.block.dto.BlockCursorResponse;
import com.yeogong.demo.block.port.BlockPort;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.performance.Performance;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 공연 차단 — {@link com.yeogong.demo.favorite.FavoriteService}를 본떴다. 신고(Report)와는 완전히
 * 독립된 기능으로, 오직 {@link BlockController}(추가/조회/해제)를 통해서만 차단 레코드가 생기고
 * 없어진다 — 차단된 공연은 그 회원의 목록/추천 조회에 더 이상 노출되지 않는다.
 */
@Service
@RequiredArgsConstructor
public class BlockService {

    private final BlockPort blockPort;
    private final PerformancePort performancePort;
    private final MemberService memberService;

    /**
     * 이미 차단돼 있으면 그대로 두고, soft-delete된 적 있으면 복원한다. 차단 대상 제약은
     * {@link Block#validateTarget}을 따른다 — KOPIS 연동 공연은 400(IllegalArgumentException)으로 거부된다.
     */
    @Transactional
    public void block(Long performanceId) {
        Member member = memberService.securityMemberRead();
        Performance performance = performancePort.findPerformanceById(performanceId);
        Block.validateTarget(performance);
        blockPort.findByMemberIdAndPerformanceId(member.getId(), performanceId)
                .ifPresentOrElse(
                        Block::restore,
                        () -> blockPort.save(Block.builder()
                                .member(member)
                                .performance(performance)
                                .build())
                );
    }

    @Transactional
    public void unblock(Long performanceId) {
        Member member = memberService.securityMemberRead();
        blockPort.findByMemberIdAndPerformanceId(member.getId(), performanceId)
                .ifPresent(Block::softDelete);
    }

    @Transactional(readOnly = true)
    public BlockCursorResponse getMyBlocks(Long cursorId) {
        Member member = memberService.securityMemberRead();
        return blockPort.findMyBlocks(member.getId(), cursorId);
    }
}
