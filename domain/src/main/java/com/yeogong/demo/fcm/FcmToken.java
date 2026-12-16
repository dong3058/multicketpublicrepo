package com.yeogong.demo.fcm;

import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.*;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

// "지금 이 fcm 토큰이 누구 것인가"는 더 이상 이 테이블이 답하지 않는다 — 그 답은 회원별 refresh
// 세션 리스트(RedisUserInfoService의 SessionEntry, Redis)에 있다. 이 테이블은 token 하나당 행 하나만
// 갖는 순수 기록용 장부로, "언제 마지막으로 (재)등록됐는지"와 "언제 소유자가 바뀌었는지"만 남긴다.
// member/platform/deleted/latest 컬럼은 전부 제거됐다 — 각각 Redis 세션의 memberId 소속,
// SessionEntry.platform, "세션에 fcmToken이 붙어있는가"로 대체됐다. 자세한 설계는
// docs/FCM_TOKEN_SESSION_DEV.md 참고.
@Entity
@Getter
@NoArgsConstructor
public class FcmToken extends BaseTime {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, unique = true)
    private String token;
    /** 이 토큰이 마지막으로 (재)등록된 시각 — 소유자가 바뀌지 않은 재등록도 갱신된다. */
    private LocalDateTime lastAcquiredAt;
    /** 이 토큰의 소유자가 실제로 바뀐(다른 세션에서 떨어져 나와 새 세션에 붙은) 마지막 시각. */
    private LocalDateTime ownershipTransferredAt;

    @Builder
    public FcmToken(String token, LocalDateTime lastAcquiredAt, LocalDateTime ownershipTransferredAt) {
        this.token = token;
        this.lastAcquiredAt = lastAcquiredAt;
        this.ownershipTransferredAt = ownershipTransferredAt;
    }

    /** 등록/재등록 시마다 호출 — ownershipTransferred는 RedisUserInfoService.attachFcmToken의 판정을 그대로 받는다. */
    public void recordAcquisition(boolean ownershipTransferred, LocalDateTime now) {
        this.lastAcquiredAt = now;
        if (ownershipTransferred) {
            this.ownershipTransferredAt = now;
        }
    }
}
