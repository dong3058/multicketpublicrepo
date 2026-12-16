package com.yeogong.demo.block.repository;

import com.yeogong.demo.block.Block;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface BlockRepository extends JpaRepository<Block, Long> {
    Optional<Block> findByMember_IdAndPerformance_Id(Long memberId, Long performanceId);
}
