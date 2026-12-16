package com.yeogong.demo.payment.service;

import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.params.ParameterizedTest;
import com.yeogong.demo.member.business.repository.BusinessAuthRepository;
import com.yeogong.demo.member.domain.entity.BusinessAuth;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.repository.MemberAdvanceRepository;
import com.yeogong.demo.payment.BankCode;
import com.yeogong.demo.payment.exception.IniAmlApiException;
import com.yeogong.demo.payment.service.IniAmlPartnerClient.IniAmlUpsertCommand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 회원 탈퇴 시 이니시스 파트너를 삭제(DEL)하지 않고, 상호명에 탈퇴 표시를 붙여 다시 등록(UPD)하는지 검증한다.
 */
@ExtendWith(MockitoExtension.class)
class PlatformPartnerClientServiceWithdrawnTest {

    private static final Long MEMBER_ID = 7L;

    @Mock private IniAmlPartnerClient iniAmlPartnerClient;
    @Mock private BusinessAuthRepository businessAuthRepository;
    @Mock private MemberAdvanceRepository memberAdvanceRepository;
    @InjectMocks private PlatformPartnerClientService platformPartnerClientService;

    @Test
    @DisplayName("탈퇴 회원의 파트너는 같은 정보로 UPD 재등록하고 상호명 앞에 탈퇴 표시를 붙인다")
    void markPartnerWithdrawn_reRegistersWithMarkedName() {
        stubPartner("여공 컴퍼니");

        platformPartnerClientService.markPartnerWithdrawn(MEMBER_ID);

        IniAmlUpsertCommand command = captureCommand();
        assertThat(command.svcDmlCd()).isEqualTo("UPD");
        assertThat(command.idMall()).isEqualTo("7");
        assertThat(command.companyName()).isEqualTo("[탈퇴회원] 여공 컴퍼니");
        assertThat(command.accountNumber()).isEqualTo("110123456789");
        assertThat(command.bankCode()).isEqualTo(BankCode.KOOKMIN.toIniAmlBankCode());
        assertThat(command.accountHolderName()).isEqualTo("홍길동");
    }

    @Test
    @DisplayName("표시를 붙여 상호명 한도(50바이트)를 넘으면 원래 상호명 뒤쪽을 잘라 맞춘다")
    void withdrawnPartnerName_truncatesToByteLimit() {
        String longName = "가".repeat(16); // 48바이트 — 등록 한도 안

        String marked = PlatformPartnerClientService.withdrawnPartnerName(longName);

        assertThat(marked).startsWith(PlatformPartnerClientService.WITHDRAWN_PARTNER_PREFIX);
        assertThat(marked.getBytes(StandardCharsets.UTF_8).length).isLessThanOrEqualTo(50);
    }

    @Test
    @DisplayName("이미 탈퇴 표시가 붙은 상호명(재시도)에는 표시를 한 번 더 붙이지 않는다")
    void withdrawnPartnerName_alreadyMarked_unchanged() {
        String marked = PlatformPartnerClientService.withdrawnPartnerName("여공 컴퍼니");

        assertThat(PlatformPartnerClientService.withdrawnPartnerName(marked)).isEqualTo(marked);
    }

    @Test
    @DisplayName("계좌 인증이 이미 없으면(후처리가 끝난 뒤 재시도) 이니시스를 호출하지 않는다")
    void markPartnerWithdrawn_noBusinessAuth_skips() {
        when(businessAuthRepository.findAllByMemberId(MEMBER_ID)).thenReturn(List.of());
        when(memberAdvanceRepository.findById(MEMBER_ID)).thenReturn(Optional.empty());

        platformPartnerClientService.markPartnerWithdrawn(MEMBER_ID);

        verifyNoInteractions(iniAmlPartnerClient);
    }

    @ParameterizedTest
    @ValueSource(strings = {"EM05", "04"})
    @DisplayName("이니시스가 EM05(수정 가능한 ID가 없습니다)·04로 거절하면 표시할 파트너가 없는 것이라 정상 처리로 끝낸다 — INS로 등록하지 않는다")
    void markPartnerWithdrawn_notRegisteredAtInicis_completesNormally(String code) {
        stubPartner("여공 컴퍼니");
        doThrow(new IniAmlApiException("이니시스 정보등록 실패: code=" + code, code)).when(iniAmlPartnerClient).upsert(any());

        assertThatCode(() -> platformPartnerClientService.markPartnerWithdrawn(MEMBER_ID)).doesNotThrowAnyException();
        verify(iniAmlPartnerClient, times(1)).upsert(any());
    }

    @Test
    @DisplayName("04가 아닌 거절은 그대로 던져 MQ 재시도에 맡긴다")
    void markPartnerWithdrawn_otherFailure_throws() {
        stubPartner("여공 컴퍼니");
        doThrow(new IniAmlApiException("이니시스 정보등록 실패: code=05", "05")).when(iniAmlPartnerClient).upsert(any());

        assertThatThrownBy(() -> platformPartnerClientService.markPartnerWithdrawn(MEMBER_ID))
                .isInstanceOf(IniAmlApiException.class);
    }

    private void stubPartner(String partnerName) {
        BusinessAuth businessAuth = BusinessAuth.builder()
                .memberId(MEMBER_ID).accountNumber("110123456789").bankCode(BankCode.KOOKMIN).partnerName(partnerName)
                .build();
        Member member = Member.builder().email("creator@test.com").nickName("창작자")
                .year(1995).month(8).day(3).build();
        ReflectionTestUtils.setField(member, "name", "홍길동");
        ReflectionTestUtils.setField(member, "id", MEMBER_ID);
        ReflectionTestUtils.setField(member, "phoneNumber", "010-1234-5678");
        when(businessAuthRepository.findAllByMemberId(MEMBER_ID)).thenReturn(List.of(businessAuth));
        when(memberAdvanceRepository.findById(MEMBER_ID)).thenReturn(Optional.of(member));
    }

    private IniAmlUpsertCommand captureCommand() {
        ArgumentCaptor<IniAmlUpsertCommand> captor = ArgumentCaptor.forClass(IniAmlUpsertCommand.class);
        verify(iniAmlPartnerClient).upsert(captor.capture());
        return captor.getValue();
    }
}
