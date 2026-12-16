package com.yeogong.demo.member.domain.entity;

import com.yeogong.demo.member.domain.BusinessAuthRegistrationStatus;
import com.yeogong.demo.payment.BankCode;
import com.yeogong.demo.util.crypto.AccountNumberConverter;
import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Member와 JPA 연관관계(@ManyToOne)를 맺지 않고 {@code memberId}를 단순 외래키 값으로만 갖는다 —
 * Member 엔티티 내부에 BusinessAuth에 대한 직접 의존성을 두지 않기 위한 의도적 설계다(양방향 연관관계로
 * 인한 Jackson 순환참조·지연로딩 문제를 원천 차단). 1:1 관계는 애플리케이션 레벨에서 강제한다 —
 * {@code BusinessAuthService.submit()}이 저장 전에 memberId 중복 여부를 확인한다.
 *
 * <p>정산 계좌 정보(bankCode/accountNumber)만 갖는다 — PortOne 파트너 등록/수정에 필요한 creator의
 * 계좌 데이터를 이 엔티티가 대표한다. 사업자등록번호 기반 검증은 더 이상 하지 않으며(PortOne 파트너는
 * 원천징수 비대상자 유형으로 등록된다), 그 대신 필요한 생년월일은 본인인증으로 이미 채워진
 * {@code Member.year/month/day}에서 가져온다.</p>
 *
 * <p>예금주명(accountHolderName)은 별도 컬럼으로 저장하지 않는다 — 본인인증에서 검증된
 * {@code Member.name}을 항상 그대로 쓰므로({@code BusinessAuthService.requireVerifiedName}) 중복
 * 저장일 뿐이며, 실명이 바뀌면 {@code Member.name}만 갱신되고 이 엔티티는 그대로라 값이 낡을 위험도
 * 있었다.</p>
 */
@Entity
@Getter
@NoArgsConstructor
public class BusinessAuth extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /**
     * 정산 계좌번호 — 휴대폰 번호({@code Member.phoneNumber})와 동일한 방식(AES-256-GCM, 랜덤 IV)으로
     * 암호화해 저장한다. {@code getAccountNumber()}로 읽으면 컨버터가 자동으로 복호화한 평문을 반환한다
     * — API 응답으로 노출할 때는 반드시 마스킹({@code BusinessAuthSummary}) 후 내보내야 한다.
     */
    @Convert(converter = AccountNumberConverter.class)
    @Column(name = "account_number")
    private String accountNumber;

    /** 정산 계좌 은행 코드. */
    @Enumerated(EnumType.STRING)
    @Column(name = "bank_code")
    private BankCode bankCode;

    /**
     * 정산 파트너(상호)명. 기존엔 PortOne 파트너 등록(outbox 이벤트)에만 쓰이고 저장되지 않아,
     * 계좌 수정 화면에 기존 상호명을 채워 줄 수 없었다. 바이트(50) 길이 제한은
     * {@code BusinessAuthService}가 검증한다.
     */
    @Column(name = "partner_name")
    private String partnerName;

    private Boolean deleted = false;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    /**
     * PortOne 파트너 등록/수정(외부 API 호출) 진행 상태. DB 저장은 이 row가 생성되는 순간 커밋되고,
     * 실제 PortOne 호출은 outbox/CDC 파이프라인을 거쳐 비동기로 이뤄지므로(BusinessAuthService 참고)
     * row 생성 시점엔 항상 PENDING이다 — SUCCESS/FAIL은 {@link #markSuccess()}/{@link #markFail()}로만
     * 바뀐다.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "registration_status", nullable = false, length = 20)
    private BusinessAuthRegistrationStatus registrationStatus = BusinessAuthRegistrationStatus.PENDING;

    @Builder
    public BusinessAuth(String accountNumber, BankCode bankCode, String partnerName, Long memberId) {
        this.accountNumber = accountNumber;
        this.bankCode = bankCode;
        this.partnerName = partnerName;
        this.memberId = memberId;
        this.deleted = false;
        this.registrationStatus = BusinessAuthRegistrationStatus.PENDING;
    }

    public void softDelete() {
        this.deleted = true;
    }

    /**
     * {@code BusinessAuthService.update()} 전용 — 항상 전체 필드를 갈아끼운다(부분 업데이트 없음).
     * 계좌번호·은행코드가 전부 바뀌지 않았다면 PortOne 계좌 실소유주 확인을 호출 측이 생략할 수 있다 —
     * 다만 검증을 수행하는 경우엔 반드시 통과한 뒤에 이 메서드를 호출해야 한다(검증 순서는 호출 측
     * 책임). registrationStatus는 이 메서드가 건드리지 않는다 — 재검증이 필요한 경우에만
     * {@code BusinessAuthService}가 새 outbox 이벤트를 발행하고, 그 처리 결과로
     * {@link #markSuccess()}/{@link #markFail()}이 별도로 호출된다.
     */
    public void update(String accountNumber, BankCode bankCode) {
        this.accountNumber = accountNumber;
        this.bankCode = bankCode;
    }

    /**
     * partnerName은 PortOne 재검증(accountInfoUnchanged) 여부와 무관하게 매번 최신 값으로
     * 갱신한다. PortOne 쪽 파트너명 동기화는 계좌정보가 바뀔 때만 이뤄지는 기존 트레이드오프를
     * 그대로 두되, 우리 DB의 조회 응답(GET)만큼은 항상 최신 입력값을 보여줘야 하기 때문이다.
     */
    public void updatePartnerName(String partnerName) {
        this.partnerName = partnerName;
    }

    /**
     * 재검증이 필요한 계좌 인증 수정({@code BusinessAuthService.update()})이 PLATFORM_PARTNER_UPDATE
     * outbox 이벤트를 발행하기 직전에 호출한다 — 이전 상태(SUCCESS/FAIL)가 그대로 남아있으면 실제로는
     * PortOne 재확인이 진행 중인데도 API 응답의 registrationStatus가 낡은 값을 보여주게 된다.
     */
    public void markPending() {
        this.registrationStatus = BusinessAuthRegistrationStatus.PENDING;
    }

    /**
     * PortOne 파트너 등록/수정 호출이 성공했을 때 소비측(RabbitMqManager)이 호출한다.
     * {@code SettlementStatus.SUCCESS}와 달리 종결 상태가 아니다 — 이미 SUCCESS인 상태에서도 계좌
     * 정보가 다시 바뀌면 재검증이 필요하므로, 언제든 다시 이 메서드나 {@link #markFail()}로 전이될 수
     * 있다(guard 없음).
     */
    public void markSuccess() {
        this.registrationStatus = BusinessAuthRegistrationStatus.SUCCESS;
    }

    /**
     * PortOne 파트너 등록/수정 호출이 실패했을 때(재시도 소진 여부와 무관하게 매 실패 시도마다) 호출한다
     * — 재시도 중이라도 현재 상태를 FAIL로 즉시 남겨 관리자/본인이 실시간으로 확인할 수 있게 한다.
     */
    public void markFail() {
        this.registrationStatus = BusinessAuthRegistrationStatus.FAIL;
    }
}
