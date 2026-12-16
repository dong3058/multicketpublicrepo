package com.yeogong.demo.settlement.controller;

import com.yeogong.demo.exception.ResourceNotFoundException;
import com.yeogong.demo.member.business.dto.BusinessAuthRequest;
import com.yeogong.demo.member.business.service.BusinessAuthService;
import com.yeogong.demo.member.dto.BusinessAuthSummary;
import com.yeogong.demo.payment.BankCode;
import com.yeogong.demo.settlement.dto.SettlementDetailResponse;
import com.yeogong.demo.settlement.service.SettlementAdminService;
import com.yeogong.demo.settlement.service.SettlementTestSupportService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("SettlementTransferTestController — 인증 없는 정산 지급요청 연동 테스트 경로")
class SettlementTransferTestControllerTest {

    @Mock private SettlementAdminService settlementAdminService;
    @Mock private SettlementTestSupportService settlementTestSupportService;
    @Mock private BusinessAuthService businessAuthService;
    @InjectMocks private SettlementTransferTestController controller;

    @Test
    @DisplayName("지급요청 — 참고 회원(5번)의 테스트 정산을 새로 만들고, 그 정산으로 관리자 정산요청과 같은 처리를 한다")
    void requestTransfer_createsSettlementForTestMemberThenRequests() {
        SettlementDetailResponse detail = mock(SettlementDetailResponse.class);
        when(settlementTestSupportService.createSettlementForTest(5L, 1_000L)).thenReturn(42L);
        when(settlementAdminService.requestPgTransfer(42L)).thenReturn(detail);

        assertThat(controller.requestTransfer(1_000L).getBody()).isSameAs(detail);
    }

    @Test
    @DisplayName("조회 — 참고 회원(5번)의 정산이면 상세를 돌려준다")
    void getDetail_testMemberSettlement() {
        SettlementDetailResponse detail = mock(SettlementDetailResponse.class);
        when(detail.getCreatorId()).thenReturn(5L);
        when(settlementAdminService.getDetail(42L)).thenReturn(detail);

        assertThat(controller.getDetail(42L).getBody()).isSameAs(detail);
    }

    @Test
    @DisplayName("조회 — 다른 회원의 정산은 404로 숨긴다")
    void getDetail_otherMemberSettlement_notFound() {
        SettlementDetailResponse detail = mock(SettlementDetailResponse.class);
        when(detail.getCreatorId()).thenReturn(7L);
        when(settlementAdminService.getDetail(42L)).thenReturn(detail);

        assertThatThrownBy(() -> controller.getDetail(42L)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("입점 등록 — 참고 회원(5번)으로 고정해 계좌인증 생략 정보등록에 위임한다")
    void registerPartner_delegatesWithFixedTestMember() {
        BusinessAuthRequest request = new BusinessAuthRequest(BankCode.KOOKMIN, "110123456789", "여공 컴퍼니");
        BusinessAuthSummary summary = mock(BusinessAuthSummary.class);
        when(businessAuthService.registerPartnerSkippingAccountVerificationForTest(5L, request)).thenReturn(summary);

        assertThat(SettlementTransferTestController.TEST_MEMBER_ID).isEqualTo(5L);
        assertThat(controller.registerPartner(request).getBody()).isSameAs(summary);
    }

    @Test
    @DisplayName("입점 등록 상태 조회 — 참고 회원(5번)의 계좌 인증 요약을 돌려준다")
    void getPartner_delegatesWithFixedTestMember() {
        BusinessAuthSummary summary = mock(BusinessAuthSummary.class);
        when(businessAuthService.getPartnerSummaryForTest(5L)).thenReturn(summary);

        assertThat(controller.getPartner().getBody()).isSameAs(summary);
    }

    @Test
    @DisplayName("settlement.test-endpoint-enabled=true일 때만 빈이 등록된다(기본 꺼짐)")
    void registeredOnlyWhenFlagEnabled() {
        ConditionalOnProperty condition = SettlementTransferTestController.class.getAnnotation(ConditionalOnProperty.class);

        assertThat(condition.prefix()).isEqualTo("settlement");
        assertThat(condition.name()).containsExactly("test-endpoint-enabled");
        assertThat(condition.havingValue()).isEqualTo("true");
        assertThat(condition.matchIfMissing()).isFalse();
    }
}
