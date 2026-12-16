package com.yeogong.demo.member.business.port;

import com.yeogong.demo.payment.BankCode;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import com.yeogong.demo.member.domain.entity.Member;

/**
 * 창작자를 PG 하위 가맹점(파트너)으로 등록·수정·탈퇴 표시.
 *
 * <p>도메인은 이 인터페이스만 의존하고, 구현체는 infra 모듈의 {@code PlatformPartnerClientService}이다.</p>
 */
public interface PlatformPartnerClient {

    void registerPartnerIfAbsent(Member member, PartnerRequest request);

    void updatePartner(Member member, PartnerRequest request);

    void markPartnerWithdrawn(Long memberId);

    /// 창작자가 정산 파트너 등록/수정 시 입력하는 값 — 생년월일(NonWhtPayer 성격 등록용)/계좌번호/
    /// 파트너명(상호명)/예금주명/은행코드.
    @Getter
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    class PartnerRequest {
        private String birthDate;
        private String accountNumber;
        private String partnerName;
        private String accountHolderName;
        private BankCode bankCode;
    }
}
