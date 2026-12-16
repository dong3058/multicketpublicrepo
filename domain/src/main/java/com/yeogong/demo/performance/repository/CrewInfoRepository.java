package com.yeogong.demo.performance.repository;

import com.yeogong.demo.performance.CrewInfo;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CrewInfoRepository extends JpaRepository<CrewInfo, Long> {
}
