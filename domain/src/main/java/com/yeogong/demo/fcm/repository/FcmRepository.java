package com.yeogong.demo.fcm.repository;

import com.yeogong.demo.fcm.FcmToken;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface FcmRepository extends JpaRepository<FcmToken,Long> {
    Optional<FcmToken> findByToken(String token);
}
