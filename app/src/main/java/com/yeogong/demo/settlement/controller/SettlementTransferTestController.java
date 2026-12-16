package com.yeogong.demo.settlement.controller;

import com.yeogong.demo.exception.ResourceNotFoundException;
import com.yeogong.demo.member.business.dto.BusinessAuthRequest;
import com.yeogong.demo.member.business.service.BusinessAuthService;
import com.yeogong.demo.member.dto.BusinessAuthSummary;
import com.yeogong.demo.settlement.dto.SettlementDetailResponse;
import com.yeogong.demo.settlement.service.SettlementAdminService;
import com.yeogong.demo.settlement.service.SettlementTestSupportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 정산 지급요청 연동 테스트용 API — 관리자 화면을 거치지 않고 로컬 API 도구 → dev 서버 → KG이니시스 경로로, 참고 회원
 * ({@link #TEST_MEMBER_ID})의 테스트 정산을 그 자리에서 만들어 관리자 "PG사 정산요청" 버튼({@code POST
 * /admin/settlement/{id}/transfer-request})과 똑같은 지급요청을 일으키고 정산 상태를 조회한다. 대상 회원을 고정해 인증 없는
 * 경로로 다른 회원의 정산·파트너를 건드리지 못하게 한다. 지급요청은 이니시스에 정보등록된 판매자에게만 나가는데 계좌인증 경로가 막혀 있어, 계좌인증을 건너뛴 정산
 * 파트너 입점 등록(정보등록)도 함께 둔다. 이니시스는 등록된 서버 IP에서 온 요청만 받으므로 로컬에서 직접 호출할 수 없어 dev 서버를 거친다.
 *
 * <p>JWT 인증 없이 열려 있는 경로라(free pass) {@code settlement.test-endpoint-enabled=true}일 때만 빈이 등록된다 —
 * 기본값 false. 누구나 실제 이니시스 지급요청(실제 돈이 나가는 요청)을 일으킬 수 있으므로 테스트가 끝나면 반드시 끄고,
 * 연동 테스트가 끝나면 KOPIS 때처럼 코드에서 지운다.</p>
 *
 * <p>지급요청은 비동기다 — 이 API는 정산을 PROCESSING으로 바꾸고 outbox 메시지를 적재한 뒤 바로 돌려준다. 실제 이니시스
 * 호출과 결과 반영(REQUESTED/FAILED)은 outbox 소비(30초 주기 폴링)가 끝난 뒤라, 결과는 조회 API로 다시 확인한다.</p>
 */
@Tag(name = "정산 지급요청 연동 테스트",
        description = "인증 없이 정산 지급요청을 일으키고 상태를 조회 (settlement.test-endpoint-enabled=true일 때만 활성)")
@RestController
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(prefix = "settlement", name = "test-endpoint-enabled", havingValue = "true")
public class SettlementTransferTestController {

    /** 연동 테스트 참고 회원 — 정산 생성·지급요청·입점 등록 대상을 이 회원으로 고정해, 인증 없는 경로로 다른 회원을 건드리지 못하게 한다. */
    static final Long TEST_MEMBER_ID = 5L;

    private final SettlementAdminService settlementAdminService;
    private final SettlementTestSupportService settlementTestSupportService;
    private final BusinessAuthService businessAuthService;

    @Operation(summary = "정산 파트너 입점 등록 (연동 테스트, 인증 불필요)",
            description = """
                    참고 회원(회원 ID 5, 고정)을 대상으로, 계좌인증(acctchk)만 건너뛰고 실제 계좌 인증 확인과 같은 흐름으로 KG이니시스 정보등록을 일으킨다 — BusinessAuth를 저장(이미 있으면 수정)하고 정보등록 메시지를 적재한 뒤 계좌 인증 요약(registrationStatus=PENDING)을 돌려준다. 실제 이니시스 정보등록(INS, 이미 등록이면 UPD)은 outbox 소비가 하며, 결과(SUCCESS/FAIL)는 조회 API로 확인한다.

                    **회원 조건**: creator이고 본인인증(실명·생년월일)이 끝나 있으며 휴대전화·이메일이 있어야 한다. 대표자명·예금주명은 회원 실명, 휴대전화·이메일·생년월일은 회원 정보에서 가져온다.

                    **실제 KG이니시스 정보등록이 나간다.**""")
    @PostMapping("/settlement-test/partner")
    public ResponseEntity<BusinessAuthSummary> registerPartner(@RequestBody @Valid BusinessAuthRequest request) {
        log.warn("[SettlementTransferTest] 인증 없는 연동 테스트 경로로 정보등록 — memberId={}", TEST_MEMBER_ID);
        return ResponseEntity.ok(businessAuthService.registerPartnerSkippingAccountVerificationForTest(TEST_MEMBER_ID, request));
    }

    @Operation(summary = "정산 파트너 입점 등록 상태 조회 (연동 테스트, 인증 불필요)",
            description = "참고 회원(회원 ID 5)의 정보등록 결과(registrationStatus: PENDING/SUCCESS/FAIL)와 등록된 계좌 정보를 확인한다. "
                    + "등록한 적이 없으면 빈 응답.")
    @GetMapping("/settlement-test/partner")
    public ResponseEntity<BusinessAuthSummary> getPartner() {
        return ResponseEntity.ok(businessAuthService.getPartnerSummaryForTest(TEST_MEMBER_ID));
    }

    @Operation(summary = "테스트 정산 생성 후 지급요청 (연동 테스트, 인증 불필요)",
            description = "참고 회원(회원 ID 5, 고정)의 정산을 그 자리에서 1건(PENDING) 만들고, 관리자 정산요청과 같은 처리(PROCESSING + "
                    + "지급요청 메시지 적재)를 한 뒤 정산 상세를 돌려준다. 정산은 회원 5번의 가장 최근 공연에 붙고, 금액은 수수료 없이 "
                    + "amount 그대로 지급 대상이다(1원 이상 100,000원 이하). **실제 KG이니시스 지급요청이 나간다.**")
    @PostMapping("/settlement-test/transfer-request")
    public ResponseEntity<SettlementDetailResponse> requestTransfer(
            @Parameter(description = "지급 금액(원), 1~100,000", required = true, example = "1000")
            @RequestParam long amount) {
        Long settlementId = settlementTestSupportService.createSettlementForTest(TEST_MEMBER_ID, amount);
        log.warn("[SettlementTransferTest] 인증 없는 연동 테스트 경로로 지급요청 — settlementId={}, amount={}", settlementId, amount);
        return ResponseEntity.ok(settlementAdminService.requestPgTransfer(settlementId));
    }

    @Operation(summary = "정산 상태 조회 (연동 테스트, 인증 불필요)",
            description = "지급요청 뒤 outbox 소비 결과(REQUESTED/FAILED, transferId, transferAttempt, lastTransferError)를 확인한다. "
                    + "참고 회원(회원 ID 5)의 정산만 조회된다.")
    @GetMapping("/settlement-test/{id}")
    public ResponseEntity<SettlementDetailResponse> getDetail(
            @Parameter(description = "정산 ID", required = true, example = "1") @PathVariable Long id) {
        SettlementDetailResponse detail = settlementAdminService.getDetail(id);
        if (!TEST_MEMBER_ID.equals(detail.getCreatorId())) {
            throw new ResourceNotFoundException("참고 회원의 정산이 아닙니다. id=" + id);
        }
        return ResponseEntity.ok(detail);
    }
}
