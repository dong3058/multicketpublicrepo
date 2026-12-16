package com.yeogong.demo.fcm.adapter;

import com.yeogong.demo.fcm.port.FcmPort;
import com.yeogong.demo.fcm.repository.FcmRepositoryAdvance;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** {@link FcmPort}의 JPA/QueryDSL 구현 — {@link FcmRepositoryAdvance}를 감싼다. */
@Component
@RequiredArgsConstructor
public class FcmPersistenceAdapter implements FcmPort {

    private final FcmRepositoryAdvance fcmRepositoryAdvance;

    @Override
    public void recordAcquisition(String token, boolean ownershipTransferred) {
        fcmRepositoryAdvance.recordAcquisition(token, ownershipTransferred);
    }
}
