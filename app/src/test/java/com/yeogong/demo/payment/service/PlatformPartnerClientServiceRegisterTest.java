package com.yeogong.demo.payment.service;

import com.yeogong.demo.member.business.port.PlatformPartnerClient.PartnerRequest;
import com.yeogong.demo.member.business.repository.BusinessAuthRepository;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.repository.MemberAdvanceRepository;
import com.yeogong.demo.payment.BankCode;
import com.yeogong.demo.payment.exception.IniAmlApiException;
import com.yeogong.demo.payment.service.IniAmlPartnerClient.IniAmlUpsertCommand;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * {@link PlatformPartnerClientService} 정보등록 재시도 — 이니시스는 이미 등록된 idMall의 INS를 02/04로, 미등록 idMall의
 * UPD를 04로 거절한다. INS 중복은 UPD로, UPD 미등록은 INS로 한 번 다시 보내 정상 처리하는지 검증한다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("PlatformPartnerClientService — 정보등록 INS 중복·UPD 미등록 재시도")
class PlatformPartnerClientServiceRegisterTest {

    @Mock private IniAmlPartnerClient iniAmlPartnerClient;
    @Mock private BusinessAuthRepository businessAuthRepository;
    @Mock private MemberAdvanceRepository memberAdvanceRepository;
    @InjectMocks private PlatformPartnerClientService platformPartnerClientService;

    private Member member;
    private PartnerRequest request;

    @BeforeEach
    void setUp() {
        member = Member.builder().email("creator@test.com").nickName("창작자").build();
        ReflectionTestUtils.setField(member, "id", 7L);
        ReflectionTestUtils.setField(member, "phoneNumber", "010-1234-5678");
        request = PartnerRequest.builder()
                .accountHolderName("홍길동")
                .accountNumber("110123456789")
                .bankCode(BankCode.KOOKMIN)
                .partnerName("여공 컴퍼니")
                .birthDate("19950803")
                .build();
    }

    private static IniAmlApiException rejected(String code) {
        return new IniAmlApiException("이니시스 정보등록 실패: code=" + code, code);
    }

    private List<String> sentSvcDmlCds(int times) {
        ArgumentCaptor<IniAmlUpsertCommand> captor = ArgumentCaptor.forClass(IniAmlUpsertCommand.class);
        verify(iniAmlPartnerClient, times(times)).upsert(captor.capture());
        return captor.getAllValues().stream().map(IniAmlUpsertCommand::svcDmlCd).toList();
    }

    @Test
    @DisplayName("INS가 성공하면 UPD를 보내지 않는다 — 휴대전화는 숫자만 보낸다")
    void insSucceeds() {
        platformPartnerClientService.registerPartnerIfAbsent(member, request);

        ArgumentCaptor<IniAmlUpsertCommand> captor = ArgumentCaptor.forClass(IniAmlUpsertCommand.class);
        verify(iniAmlPartnerClient).upsert(captor.capture());
        assertThat(captor.getValue().svcDmlCd()).isEqualTo("INS");
        assertThat(captor.getValue().phoneNumber()).isEqualTo("01012345678");
    }

    @ParameterizedTest
    @ValueSource(strings = {"EM04", "02", "04"})
    @DisplayName("INS가 02/04로 거절되고 UPD가 성공하면(이미 등록된 파트너) 예외 없이 끝난다")
    void insRejectedAsDuplicate_updSucceeds(String code) {
        doThrow(rejected(code)).when(iniAmlPartnerClient)
                .upsert(argThat(command -> command != null && "INS".equals(command.svcDmlCd())));

        assertThatCode(() -> platformPartnerClientService.registerPartnerIfAbsent(member, request))
                .doesNotThrowAnyException();
        assertThat(sentSvcDmlCds(2)).containsExactly("INS", "UPD");
    }

    @Test
    @DisplayName("INS가 02로 거절되고 UPD도 거절되면(정말 미등록) 원래 INS 에러를 던진다")
    void insRejected_updAlsoRejected_throwsInsError() {
        IniAmlApiException insFailure = rejected("02");
        IniAmlApiException updFailure = rejected("04");
        doThrow(insFailure, updFailure).when(iniAmlPartnerClient).upsert(any());

        assertThatThrownBy(() -> platformPartnerClientService.registerPartnerIfAbsent(member, request))
                .isSameAs(insFailure)
                .satisfies(e -> assertThat(e.getSuppressed()).containsExactly(updFailure));
        assertThat(sentSvcDmlCds(2)).containsExactly("INS", "UPD");
    }

    @ParameterizedTest
    @ValueSource(strings = {"01", "03", "05", "EM05", "EM06"})
    @DisplayName("이미 등록된 것과 무관한 코드(01 미등록 IP·03 계좌 성명 불일치·05 기타 장애)는 UPD로 재시도하지 않는다")
    void unrelatedCode_noFallback(String code) {
        doThrow(rejected(code)).when(iniAmlPartnerClient).upsert(any());

        assertThatThrownBy(() -> platformPartnerClientService.registerPartnerIfAbsent(member, request))
                .isInstanceOf(IniAmlApiException.class);
        assertThat(sentSvcDmlCds(1)).containsExactly("INS");
    }

    @Test
    @DisplayName("통신 실패(응답 code 없음)는 UPD로 재시도하지 않고 그대로 던진다 — 재시도는 MQ가 맡는다")
    void communicationFailure_noFallback() {
        doThrow(new IniAmlApiException("통신 오류", new RuntimeException("timeout"))).when(iniAmlPartnerClient).upsert(any());

        assertThatThrownBy(() -> platformPartnerClientService.registerPartnerIfAbsent(member, request))
                .isInstanceOf(IniAmlApiException.class);
        assertThat(sentSvcDmlCds(1)).containsExactly("INS");
    }

    @ParameterizedTest
    @ValueSource(strings = {"EM05", "04"})
    @DisplayName("updatePartner — UPD가 EM05(수정 가능한 ID가 없습니다)·04로 거절되면 INS로 등록해 정상 처리한다")
    void updRejectedAsNotRegistered_insSucceeds(String code) {
        doThrow(rejected(code)).when(iniAmlPartnerClient)
                .upsert(argThat(command -> command != null && "UPD".equals(command.svcDmlCd())));

        assertThatCode(() -> platformPartnerClientService.updatePartner(member, request)).doesNotThrowAnyException();
        assertThat(sentSvcDmlCds(2)).containsExactly("UPD", "INS");
    }

    @Test
    @DisplayName("updatePartner — UPD 04 뒤 INS도 거절되면(이니시스 내부 오류 등) 원래 UPD 에러를 던진다")
    void updRejected_insAlsoRejected_throwsUpdError() {
        IniAmlApiException updFailure = rejected("04");
        IniAmlApiException insFailure = rejected("02");
        doThrow(updFailure, insFailure).when(iniAmlPartnerClient).upsert(any());

        assertThatThrownBy(() -> platformPartnerClientService.updatePartner(member, request))
                .isSameAs(updFailure)
                .satisfies(e -> assertThat(e.getSuppressed()).containsExactly(insFailure));
    }

    @ParameterizedTest
    @ValueSource(strings = {"01", "02", "03", "05", "EM04", "EM06"})
    @DisplayName("updatePartner — 04가 아닌 거절은 INS로 넘어가지 않는다")
    void updRejectedOtherCode_noFallback(String code) {
        doThrow(rejected(code)).when(iniAmlPartnerClient).upsert(any());

        assertThatThrownBy(() -> platformPartnerClientService.updatePartner(member, request))
                .isInstanceOf(IniAmlApiException.class);
        assertThat(sentSvcDmlCds(1)).containsExactly("UPD");
    }

    @Test
    @DisplayName("updatePartner — 통신 실패(응답 code 없음)는 INS로 넘어가지 않는다")
    void updCommunicationFailure_noFallback() {
        doThrow(new IniAmlApiException("통신 오류", new RuntimeException("timeout"))).when(iniAmlPartnerClient).upsert(any());

        assertThatThrownBy(() -> platformPartnerClientService.updatePartner(member, request))
                .isInstanceOf(IniAmlApiException.class);
        assertThat(sentSvcDmlCds(1)).containsExactly("UPD");
    }
}
