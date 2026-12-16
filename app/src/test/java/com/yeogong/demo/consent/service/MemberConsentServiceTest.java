package com.yeogong.demo.consent.service;

import com.yeogong.demo.consent.port.ConsentPort;
import com.yeogong.demo.consent.ConsentDocument;
import com.yeogong.demo.consent.ConsentType;
import com.yeogong.demo.consent.MemberConsent;
import com.yeogong.demo.consent.dto.ConsentItemRequest;
import com.yeogong.demo.member.domain.entity.Member;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
@DisplayName("MemberConsentService.saveSignupConsents — 가입 시 동의 목록은 선택, 보냈다면 필수 3종 모두 동의해야 한다")
class MemberConsentServiceTest {

    @Mock private ConsentPort consentPort;
    @InjectMocks private MemberConsentService memberConsentService;

    private Member member;

    @BeforeEach
    void setUp() {
        member = mock(Member.class);
        lenient().when(member.getId()).thenReturn(1L);
        for (ConsentType type : ConsentType.values()) {
            Long id = (long) (type.ordinal() + 1);
            ConsentDocument document = new ConsentDocument(type, "본문", BigDecimal.ONE);
            ReflectionTestUtils.setField(document, "id", id);
            lenient().when(consentPort.findById(id)).thenReturn(Optional.of(document));
        }
        lenient().when(consentPort.findByMember_IdAndType(any(), any())).thenReturn(Optional.empty());
    }

    private ConsentItemRequest item(ConsentType type, boolean agreed) {
        ConsentItemRequest request = new ConsentItemRequest();
        ReflectionTestUtils.setField(request, "documentId", (long) (type.ordinal() + 1));
        ReflectionTestUtils.setField(request, "agreed", agreed);
        return request;
    }

    @Test
    @DisplayName("동의 목록이 null이면 아무것도 하지 않고 통과한다")
    void nullConsents_passes() {
        memberConsentService.saveSignupConsents(member, null);

        verifyNoInteractions(consentPort, consentPort);
    }

    @Test
    @DisplayName("동의 목록이 빈 배열이어도 아무것도 하지 않고 통과한다")
    void emptyConsents_passes() {
        memberConsentService.saveSignupConsents(member, List.of());

        verifyNoInteractions(consentPort, consentPort);
    }

    @Test
    @DisplayName("필수 3종과 마케팅이 모두 agreed=true이면 4건 저장한다")
    void allAgreed_savesAll() {
        memberConsentService.saveSignupConsents(member, List.of(
                item(ConsentType.SERVICE_TERMS, true), item(ConsentType.PRIVACY_POLICY, true),
                item(ConsentType.AGE_OVER_14, true), item(ConsentType.MARKETING, true)));

        verify(consentPort, org.mockito.Mockito.times(4)).save(any(MemberConsent.class));
    }

    @Test
    @DisplayName("마케팅(선택)이 agreed=false여도 필수가 true이면 통과하고 거부 사실도 저장한다")
    void marketingRefused_passes() {
        memberConsentService.saveSignupConsents(member, List.of(
                item(ConsentType.SERVICE_TERMS, true), item(ConsentType.PRIVACY_POLICY, true),
                item(ConsentType.AGE_OVER_14, true), item(ConsentType.MARKETING, false)));

        verify(consentPort, org.mockito.Mockito.times(4)).save(any(MemberConsent.class));
    }

    @Test
    @DisplayName("필수 항목 하나라도 agreed=false이면 IllegalArgumentException(400)이고 아무것도 저장하지 않는다")
    void requiredRefused_throws() {
        assertThatThrownBy(() -> memberConsentService.saveSignupConsents(member, List.of(
                item(ConsentType.SERVICE_TERMS, true), item(ConsentType.PRIVACY_POLICY, false),
                item(ConsentType.AGE_OVER_14, true))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("필수 약관에 동의해야 회원가입할 수 있습니다");

        verify(consentPort, never()).save(any(MemberConsent.class));
    }

    @Test
    @DisplayName("필수 항목이 목록에서 빠져 있어도(거부가 아니라 누락) IllegalArgumentException(400)이고 아무것도 저장하지 않는다")
    void requiredMissing_throws() {
        assertThatThrownBy(() -> memberConsentService.saveSignupConsents(member, List.of(
                item(ConsentType.SERVICE_TERMS, true), item(ConsentType.MARKETING, true))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("필수 약관에 동의해야 회원가입할 수 있습니다");

        verify(consentPort, never()).save(any(MemberConsent.class));
    }
}
