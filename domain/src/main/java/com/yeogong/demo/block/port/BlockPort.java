package com.yeogong.demo.block.port;

import com.yeogong.demo.block.Block;
import com.yeogong.demo.block.dto.BlockCursorResponse;

import java.util.Optional;

/**
 * 차단(Block) 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은
 * {@link com.yeogong.demo.block.adapter.BlockPersistenceAdapter}가 맡는다.
 */
public interface BlockPort {

    Optional<Block> findByMemberIdAndPerformanceId(Long memberId, Long performanceId);

    Block save(Block block);

    /** 내 차단 목록 — blockId 최신순 cursor 페이징. */
    BlockCursorResponse findMyBlocks(Long memberId, Long cursorId);

    /** 회원 탈퇴 시 그 회원의 차단을 soft-delete된 행까지 포함해 행째 지운다. */
    void deleteAllByMemberId(Long memberId);

    /** 공연 삭제 시 그 공연에 걸린 차단을 soft-delete한다. */
    void softDeleteAllByPerformanceId(Long performanceId);
}
