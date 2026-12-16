package com.yeogong.demo.fcm.port;


/** fcm 저장소 out port — 서비스는 이 인터페이스만 알고, 실제 JPA/QueryDSL 접근은 {@link com.yeogong.demo.fcm.adapter.FcmPersistenceAdapter}가 맡는다. */
public interface FcmPort {

    void recordAcquisition(String token, boolean ownershipTransferred);
}
