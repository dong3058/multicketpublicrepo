package com.yeogong.demo.userlog.repository;

import com.yeogong.demo.userlog.UserLog;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserLogRepository extends JpaRepository<UserLog, Long> {
}
