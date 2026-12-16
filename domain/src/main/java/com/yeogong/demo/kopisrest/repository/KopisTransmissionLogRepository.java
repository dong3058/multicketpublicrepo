package com.yeogong.demo.kopisrest.repository;

import com.yeogong.demo.kopisrest.entity.KopisTransmissionLog;
import org.springframework.data.jpa.repository.JpaRepository;

public interface KopisTransmissionLogRepository extends JpaRepository<KopisTransmissionLog, Long> {
}
