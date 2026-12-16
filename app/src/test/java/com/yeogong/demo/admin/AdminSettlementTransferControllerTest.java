package com.yeogong.demo.admin;

import com.yeogong.demo.settlement.SettlementStatus;
import com.yeogong.demo.settlement.dto.SettlementDetailResponse;
import com.yeogong.demo.settlement.dto.SettlementTransferResultUpdateRequest;
import com.yeogong.demo.settlement.service.SettlementAdminService;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link AdminController}의 정산 지급요청 재시도·결과 정정 엔드포인트 — 서비스에 위임하고 상세를 200으로 돌려준다.
 * 결과 정정 요청 본문의 검증 제약(상태 필수, 사유 필수·400자 이하)도 함께 본다.
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("AdminController — 정산 지급요청 재시도·결과 정정")
class AdminSettlementTransferControllerTest {

    private static ValidatorFactory validatorFactory;
    private static Validator validator;

    @Mock private SettlementAdminService settlementAdminService;

    @InjectMocks private AdminController controller;

    @BeforeAll
    static void initValidator() {
        validatorFactory = Validation.buildDefaultValidatorFactory();
        validator = validatorFactory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        validatorFactory.close();
    }

    @Test
    @DisplayName("POST /settlement/{id}/transfer-retry — 재시도를 위임하고 상세를 200으로 돌려준다")
    void retry_delegates() {
        SettlementDetailResponse detail = mock(SettlementDetailResponse.class);
        when(settlementAdminService.retryPgTransfer(42L)).thenReturn(detail);

        ResponseEntity<SettlementDetailResponse> result = controller.retrySettlementPgTransfer(42L);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).isSameAs(detail);
        verify(settlementAdminService).retryPgTransfer(42L);
    }

    @Test
    @DisplayName("PATCH /settlement/{id}/transfer-result — 요청 본문을 그대로 넘기고 상세를 200으로 돌려준다")
    void override_delegates() {
        SettlementDetailResponse detail = mock(SettlementDetailResponse.class);
        SettlementTransferResultUpdateRequest request =
                new SettlementTransferResultUpdateRequest(SettlementStatus.REQUESTED, "이니시스 지급 확인");
        when(settlementAdminService.overrideTransferResult(42L, request)).thenReturn(detail);

        ResponseEntity<SettlementDetailResponse> result = controller.overrideSettlementTransferResult(42L, request);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).isSameAs(detail);
        verify(settlementAdminService).overrideTransferResult(42L, request);
    }

    @Test
    @DisplayName("결과 정정 요청 — 상태·사유가 있으면 통과한다")
    void request_valid() {
        assertThat(validator.validate(
                new SettlementTransferResultUpdateRequest(SettlementStatus.FAILED, "미지급 확인"))).isEmpty();
    }

    @Test
    @DisplayName("결과 정정 요청 — 상태가 없으면 거절한다")
    void request_nullStatus_invalid() {
        assertThat(propertyPaths(validator.validate(
                new SettlementTransferResultUpdateRequest(null, "사유")))).containsExactly("status");
    }

    @Test
    @DisplayName("결과 정정 요청 — 사유가 비었거나 400자를 넘으면 거절한다")
    void request_blankOrLongReason_invalid() {
        assertThat(propertyPaths(validator.validate(
                new SettlementTransferResultUpdateRequest(SettlementStatus.REQUESTED, "  ")))).containsExactly("reason");
        assertThat(propertyPaths(validator.validate(
                new SettlementTransferResultUpdateRequest(SettlementStatus.REQUESTED, "가".repeat(401)))))
                .containsExactly("reason");
        assertThat(validator.validate(
                new SettlementTransferResultUpdateRequest(SettlementStatus.REQUESTED, "가".repeat(400)))).isEmpty();
    }

    private static Set<String> propertyPaths(Set<ConstraintViolation<SettlementTransferResultUpdateRequest>> violations) {
        return violations.stream().map(v -> v.getPropertyPath().toString())
                .collect(java.util.stream.Collectors.toSet());
    }
}
