package com.yeogong.demo.payment.service;

import com.yeogong.demo.config.payment.PaymentCircuitBreakerConfig;
import com.yeogong.demo.payment.exception.IniPayReqApiException;
import com.yeogong.demo.payment.exception.PlatformTransferException;
import com.yeogong.demo.payment.service.IniPayReqClient.IniPayReqCommand;
import com.yeogong.demo.payment.service.IniPayReqClient.IniPayReqResponse;
import com.yeogong.demo.settlement.dto.PayoutOutcome;
import com.yeogong.demo.settlement.dto.PayoutRequest;
import com.yeogong.demo.settlement.port.PlatformTransferClient;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.format.DateTimeFormatter;
import java.util.Set;

/**
 * KG이니시스 AML "지급요청" 호출을 우리 도메인 값({@link PayoutRequest}, {@link PayoutOutcome})과 이니시스 필드 사이에서
 * 옮긴다. 실제 HTTP 호출은 {@link IniPayReqClient}가 맡는다. (https://manual.inicis.com/iniweb/opmall_aml.html #req)
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PlatformTransferClientService implements PlatformTransferClient {

    private static final DateTimeFormatter PAY_DATE_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");

    /**
     * 접수 코드 — SB01(지급요청 데이터 등록 성공), SB05(고객확인이행 대상이지만 지급요청 데이터 등록은 성공).
     * SB05를 거절로 보면 PENDING으로 초기화돼 관리자가 다시 지급요청할 때 새 X-Request-ID로 한 번 더 접수되므로 이중
     * 지급이 날 수 있다.
     */
    private static final Set<String> RESULT_CODES_ACCEPTED = Set.of("SB01", "SB05");
    /** "X-Request-ID는 중복 접수 불가능합니다" — 같은 X-Request-ID로 이미 접수된 요청이라는 뜻이다. */
    private static final String RESULT_CODE_DUPLICATE_REQUEST_ID = "EH06";

    // TODO: 차수구분(clService) — 매뉴얼상 "0"(익일지급)/"2"(당일지급)/"3"(비영업일) 중 하나를 골라야 한다.
    // dtPay는 항상 오늘 이후의 영업일로 정해 보내므로(SettlementDateCalculator.resolvePayDate) "0"을 고정값으로
    // 가정했다 — dtPay가 익일보다 먼 미래여도 "익일지급"으로 받는지는 이니시스 기술지원 확인이 필요하다.
    private static final String CL_SERVICE_NEXT_DAY = "0";

    // 취소/삭제(svcDmlCd="DEL") 플로우는 아직 구현하지 않았다 — 등록만 지원한다.
    private static final String SVC_DML_CD_REGISTER = "INS";

    // TODO: 서비스타입(svcType) — PlatformPartnerClientService의 SVC_TYPE_PAYOUT과 동일한 가정("REQ"=지급).
    private static final String SVC_TYPE_PAYOUT = "REQ";

    private final IniPayReqClient iniPayReqClient;

    /**
     * 지급요청. SB01·SB05는 접수, EH06은 같은 X-Request-ID로 이미 접수된 중복, 그 외 code는 거절로 돌려준다.
     *
     * @throws PlatformTransferException 통신 실패 — 이니시스가 접수했는지 알 수 없다
     */
    @CircuitBreaker(name = PaymentCircuitBreakerConfig.PORTONE_CIRCUIT_BREAKER)
    @Override
    public PayoutOutcome requestPayout(PayoutRequest request) {
        IniPayReqCommand command = new IniPayReqCommand(
                request.idMall(),
                request.payDate().format(PAY_DATE_FORMAT),
                String.valueOf(request.amount()),
                CL_SERVICE_NEXT_DAY,
                SVC_DML_CD_REGISTER,
                SVC_TYPE_PAYOUT
        );
        IniPayReqResponse response;
        try {
            response = iniPayReqClient.payReq(command, request.requestId());
        } catch (IniPayReqApiException e) {
            throw new PlatformTransferException(
                    "정산건 지급요청 중 통신 오류가 발생했습니다. requestId=" + request.requestId(), e);
        }

        if (response.code() != null && RESULT_CODES_ACCEPTED.contains(response.code())) {
            if (!"SB01".equals(response.code())) {
                log.warn("[PlatformTransferClient] 지급요청 접수({}) — 고객확인이행 대상. requestId={}, msg={}",
                        response.code(), request.requestId(), response.msg());
            }
            return PayoutOutcome.accepted(response.code());
        }
        if (RESULT_CODE_DUPLICATE_REQUEST_ID.equals(response.code())) {
            log.info("[PlatformTransferClient] 지급요청 중복 접수(EH06) — requestId={}", request.requestId());
            return PayoutOutcome.duplicate(response.code());
        }
        log.error("[PlatformTransferClient] 지급요청 거절 — requestId={}, code={}, msg={}",
                request.requestId(), response.code(), response.msg());
        return PayoutOutcome.rejected(response.code(), response.msg());
    }
}
