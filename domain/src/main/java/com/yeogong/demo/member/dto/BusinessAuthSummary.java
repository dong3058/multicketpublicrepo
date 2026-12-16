package com.yeogong.demo.member.dto;

import com.yeogong.demo.member.domain.BusinessAuthRegistrationStatus;
import com.yeogong.demo.member.domain.entity.BusinessAuth;
import com.yeogong.demo.payment.BankCode;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

@Getter
@Schema(description = "creator 계좌 인증 정보 (본인 정보 조회 시 memberType이 CREATOR일 때만 포함)")
public class BusinessAuthSummary {

    @Schema(description = "정산 계좌 예금주명", example = "홍길동")
    private final String accountHolderName;

    @Schema(description = "정산 계좌번호 — 앞 3자리만 노출하고 나머지는 마스킹(*) 처리된 값", example = "110*********")
    private final String accountNumber;

    @Schema(description = "정산 계좌 은행 코드")
    private final BankCode bankCode;

    @Schema(description = "정산 파트너(상호)명 (최대 50바이트)", example = "여공 컴퍼니")
    private final String partnerName;

    @Schema(description = "PortOne 파트너 등록/수정 진행 상태 — PENDING(등록 처리 중, 비동기로 잠시 뒤 " +
            "SUCCESS/FAIL로 바뀜)/SUCCESS(등록 완료)/FAIL(등록 실패, 재시도 대상)")
    private final BusinessAuthRegistrationStatus registrationStatus;

    private BusinessAuthSummary(String accountHolderName, String accountNumber, BankCode bankCode,
                                 String partnerName, BusinessAuthRegistrationStatus registrationStatus) {
        this.accountHolderName = accountHolderName;
        this.accountNumber = accountNumber;
        this.bankCode = bankCode;
        this.partnerName = partnerName;
        this.registrationStatus = registrationStatus;
    }

    /**
     * accountHolderName은 {@code BusinessAuth}가 더 이상 갖지 않는다(본인인증된 {@code Member.name}과
     * 항상 같으므로 중복 저장하지 않음) — 호출 측이 그 값을 직접 넘겨야 한다.
     */
    public static BusinessAuthSummary from(BusinessAuth businessAuth, String accountHolderName) {
        return new BusinessAuthSummary(
                accountHolderName,
                maskAccountNumber(businessAuth.getAccountNumber()),
                businessAuth.getBankCode(),
                businessAuth.getPartnerName(),
                businessAuth.getRegistrationStatus()
        );
    }

    /** 복호화된 계좌번호를 API 응답으로 내보낼 때는 앞 3자리만 남기고 나머지를 마스킹한다. */
    private static String maskAccountNumber(String accountNumber) {
        if (accountNumber == null || accountNumber.length() <= 3) {
            return accountNumber;
        }
        return accountNumber.substring(0, 3) + "*".repeat(accountNumber.length() - 3);
    }
}
