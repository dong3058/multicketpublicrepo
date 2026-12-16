package com.yeogong.demo.fcm.repository;

import com.yeogong.demo.fcm.FcmToken;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

// FcmToken이 token 하나당 행 하나뿐인 순수 장부로 바뀌면서(docs/FCM_TOKEN_SESSION_DEV.md) DB 쪽은
// upsert 한 메서드만 있으면 충분해졌다 — "누가/어느 os인지/유효한지" 조회는 전부 Redis
// (RedisUserInfoService)로 옮겨갔다.
@Repository
@RequiredArgsConstructor
public class FcmRepositoryAdvance {

    private final FcmRepository fcmRepository;

    /**
     * FCM 토큰 (재)등록 시마다 호출하는 upsert. token이 이미 장부에 있으면 그 행을 갱신하고(더티
     * 체킹), 처음 보는 token이면 새로 만든다. ownershipTransferred는
     * {@code RedisUserInfoService.attachFcmToken}의 판정을 그대로 받아 ownershipTransferredAt
     * 갱신 여부를 결정한다.
     */
    @Transactional
    public void recordAcquisition(String token, boolean ownershipTransferred) {
        LocalDateTime now = LocalDateTime.now();
        fcmRepository.findByToken(token).ifPresentOrElse(
                existing -> existing.recordAcquisition(ownershipTransferred, now),
                () -> fcmRepository.save(FcmToken.builder()
                        .token(token)
                        .lastAcquiredAt(now)
                        .ownershipTransferredAt(ownershipTransferred ? now : null)
                        .build())
        );
    }
}
