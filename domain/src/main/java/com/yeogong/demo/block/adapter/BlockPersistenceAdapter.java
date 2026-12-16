package com.yeogong.demo.block.adapter;

import com.yeogong.demo.block.Block;
import com.yeogong.demo.block.dto.BlockCursorResponse;
import com.yeogong.demo.block.port.BlockPort;
import com.yeogong.demo.block.repository.BlockRepository;
import com.yeogong.demo.block.repository.BlockRepositoryAdvance;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/** {@link BlockPort}의 JPA/QueryDSL 구현 — Spring Data 저장소와 QueryDSL 저장소를 감싼다. */
@Component
@RequiredArgsConstructor
public class BlockPersistenceAdapter implements BlockPort {

    private final BlockRepository blockRepository;
    private final BlockRepositoryAdvance blockRepositoryAdvance;

    @Override
    public Optional<Block> findByMemberIdAndPerformanceId(Long memberId, Long performanceId) {
        return blockRepository.findByMember_IdAndPerformance_Id(memberId, performanceId);
    }

    @Override
    public Block save(Block block) {
        return blockRepository.save(block);
    }

    @Override
    public BlockCursorResponse findMyBlocks(Long memberId, Long cursorId) {
        return blockRepositoryAdvance.getMyBlocks(memberId, cursorId);
    }

    @Override
    public void deleteAllByMemberId(Long memberId) {
        blockRepositoryAdvance.deleteAllByMemberId(memberId);
    }

    @Override
    public void softDeleteAllByPerformanceId(Long performanceId) {
        blockRepositoryAdvance.softDeleteAllByPerformanceId(performanceId);
    }
}
