package com.yeogong.demo.payment.repository;

import com.yeogong.demo.payment.entity.OrderMemberSnapshot;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderMemberSnapshotRepository extends JpaRepository<OrderMemberSnapshot, Long> {
}
