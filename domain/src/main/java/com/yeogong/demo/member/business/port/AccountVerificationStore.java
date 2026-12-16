package com.yeogong.demo.member.business.port;

import com.yeogong.demo.member.business.dto.PendingAccountVerification;
import java.util.Optional;

/**
 * 계좌 1원 인증 진행 상태 저장소(Redis).
 *
 * <p>도메인은 이 인터페이스만 의존하고, 구현체는 infra 모듈의 {@code AccountVerificationRedisService}이다.</p>
 */
public interface AccountVerificationStore {

    void save(String mTxid, PendingAccountVerification pending);

    Optional<PendingAccountVerification> getAndDelete(String mTxid);
}
