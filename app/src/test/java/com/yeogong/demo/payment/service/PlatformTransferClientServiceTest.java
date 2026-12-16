package com.yeogong.demo.payment.service;

import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import com.yeogong.demo.payment.exception.IniPayReqApiException;
import com.yeogong.demo.payment.exception.PlatformTransferException;
import com.yeogong.demo.payment.service.IniPayReqClient.IniPayReqCommand;
import com.yeogong.demo.payment.service.IniPayReqClient.IniPayReqResponse;
import com.yeogong.demo.settlement.dto.PayoutOutcome;
import com.yeogong.demo.settlement.dto.PayoutRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link PlatformTransferClientService} — 지급요청 응답 code를 접수/중복/거절로 나누는지, 통신 실패만 예외로
 * 올리는지 검증한다.
 */
@ExtendWith(MockitoExtension.class)
class PlatformTransferClientServiceTest {

    @Mock
    private IniPayReqClient iniPayReqClient;

    @InjectMocks
    private PlatformTransferClientService platformTransferClientService;

    private static final PayoutRequest REQUEST =
            new PayoutRequest("settlement-transfer-42-1", "7", LocalDate.of(2026, 3, 2), 10_000L);

    @Nested
    @DisplayName("requestPayout")
    class RequestPayout {

        @Test
        @DisplayName("요청 값을 이니시스 필드로 옮기고, X-Request-ID는 요청에 담긴 값 그대로 보낸다")
        void mapsFields() {
            when(iniPayReqClient.payReq(any(), anyString())).thenReturn(new IniPayReqResponse("SB01", "정상"));

            platformTransferClientService.requestPayout(REQUEST);

            ArgumentCaptor<IniPayReqCommand> command = ArgumentCaptor.forClass(IniPayReqCommand.class);
            verify(iniPayReqClient).payReq(command.capture(), eq("settlement-transfer-42-1"));
            assertThat(command.getValue().idMall()).isEqualTo("7");
            assertThat(command.getValue().dtPay()).isEqualTo("20260302");
            assertThat(command.getValue().amtSupply()).isEqualTo("10000");
            assertThat(command.getValue().clService()).isEqualTo("0");
            assertThat(command.getValue().svcDmlCd()).isEqualTo("INS");
            assertThat(command.getValue().svcType()).isEqualTo("REQ");
        }

        @ParameterizedTest
        @ValueSource(strings = {"SB01", "SB05"})
        @DisplayName("SB01·SB05(고객확인이행 대상이지만 등록 성공) → ACCEPTED — SB05를 거절로 보면 재요청 때 이중 접수된다")
        void accepted(String code) {
            when(iniPayReqClient.payReq(any(), anyString())).thenReturn(new IniPayReqResponse(code, "정상"));

            assertThat(platformTransferClientService.requestPayout(REQUEST).type())
                    .isEqualTo(PayoutOutcome.Type.ACCEPTED);
        }

        @Test
        @DisplayName("EH06 → DUPLICATE (성공으로 단정하지 않는다)")
        void eh06_duplicate() {
            when(iniPayReqClient.payReq(any(), anyString())).thenReturn(new IniPayReqResponse("EH06", "중복"));

            assertThat(platformTransferClientService.requestPayout(REQUEST).type())
                    .isEqualTo(PayoutOutcome.Type.DUPLICATE);
        }

        @Test
        @DisplayName("그 외 code → REJECTED, code·msg를 함께 담는다")
        void otherCode_rejected() {
            when(iniPayReqClient.payReq(any(), anyString())).thenReturn(new IniPayReqResponse("EH99", "계좌 오류"));

            PayoutOutcome outcome = platformTransferClientService.requestPayout(REQUEST);

            assertThat(outcome.type()).isEqualTo(PayoutOutcome.Type.REJECTED);
            assertThat(outcome.code()).isEqualTo("EH99");
            assertThat(outcome.message()).isEqualTo("계좌 오류");
        }

        @Test
        @DisplayName("통신 실패(IniPayReqApiException) → PlatformTransferException으로 감싸 던진다")
        void communicationFailure_throws() {
            when(iniPayReqClient.payReq(any(), anyString())).thenThrow(new IniPayReqApiException("타임아웃"));

            assertThatThrownBy(() -> platformTransferClientService.requestPayout(REQUEST))
                    .isInstanceOf(PlatformTransferException.class);
        }
    }
}
