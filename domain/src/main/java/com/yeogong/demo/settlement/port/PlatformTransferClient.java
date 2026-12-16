package com.yeogong.demo.settlement.port;

import com.yeogong.demo.settlement.dto.PayoutOutcome;
import com.yeogong.demo.settlement.dto.PayoutRequest;


/**
 * 정산금 지급요청(PG 이체).
 *
 * <p>도메인은 이 인터페이스만 의존하고, 구현체는 infra 모듈의 {@code PlatformTransferClientService}이다.</p>
 */
public interface PlatformTransferClient {

    /**
     * 이니시스 지급요청.
     *
     * @throws com.yeogong.demo.payment.exception.PlatformTransferException 통신 실패처럼 이니시스가 접수했는지
     *                                                                       알 수 없을 때
     */
    PayoutOutcome requestPayout(PayoutRequest request);

}
