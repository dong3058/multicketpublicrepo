package com.yeogong.demo.member.business.service;

import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.member.business.port.BusinessAuthPort;
import com.yeogong.demo.member.service.MemberCacheRefresher;
import com.yeogong.demo.exception.ResourceNotFoundException;

import com.yeogong.demo.event.event.PlatformPartnerRegistrationEvent;
import com.yeogong.demo.member.business.dto.PendingAccountVerification;
import com.yeogong.demo.member.domain.entity.BusinessAuth;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link BusinessAuthService}의 DB 쓰기 구간만 모은 빈 — 계좌 인증 확인({@code confirmVerification})과
 * 파트너 등록/수정 outbox 소비({@code processRegistration}/{@code processUpdate})는 이니시스 HTTP 호출을
 * 트랜잭션 밖에서 하고, 그 앞뒤의 저장·상태 반영만 여기서 짧은 트랜잭션으로 처리한다.
 *
 * <p>같은 빈 안에서 트랜잭션 메서드를 부르면 프록시를 우회하므로 self-injection 대신 별도 빈으로 분리했다
 * ({@code SocialLoginMemberService}, {@code SettlementTransferResultService}와 같은 방식).</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BusinessAuthWriteService {

    private final BusinessAuthPort businessAuthPort;
    private final MemberPort memberPort;
    private final OutboxEventPublisher outboxEventPublisher;
    private final MemberCacheRefresher memberCacheRefresher;

    /**
     * STEP3/4로 확인된 계좌 인증 결과를 {@code BusinessAuth}에 저장/갱신하고, 이니시스 AML 파트너
     * 등록/수정은 같은 트랜잭션에서 outbox로 적재한다 — 실제 호출은 커밋 이후
     * {@code BusinessAuthService.processRegistration}/{@code processUpdate}가 한다.
     */
    @Transactional
    public void applyVerifiedPartner(Long memberId, PendingAccountVerification pending) {
        if (pending.isUpdate()) {
            BusinessAuth businessAuth = businessAuthPort.findByMemberIdAndDeletedFalse(memberId)
                    .orElseThrow(() -> new ResourceNotFoundException("등록된 계좌 인증이 없어 수정할 수 없습니다."));
            businessAuth.update(pending.accountNumber(), pending.bankCode());
            // 재인증이 필요했던 경로는 initiateUpdateInternal이 partnerName을 미리
            // 반영하지 않고 미뤄뒀으므로, 계좌 정보가 실제로 확정되는 지금 함께 반영한다.
            businessAuth.updatePartnerName(pending.partnerName());
            // 파트너 수정이 비동기로 끝날 때까지 이전 SUCCESS가 그대로 보이지 않도록 진행 중으로 되돌린다.
            businessAuth.markPending();
            outboxEventPublisher.publish(OutboxEventType.PLATFORM_PARTNER_UPDATE,
                    new PlatformPartnerRegistrationEvent(businessAuth.getId(), memberId, pending.partnerName()));
        } else {
            BusinessAuth saved = businessAuthPort.save(BusinessAuth.builder()
                    .memberId(memberId)
                    .accountNumber(pending.accountNumber())
                    .bankCode(pending.bankCode())
                    .partnerName(pending.partnerName())
                    .build());
            outboxEventPublisher.publish(OutboxEventType.PLATFORM_PARTNER_REGISTER,
                    new PlatformPartnerRegistrationEvent(saved.getId(), memberId, pending.partnerName()));
        }
    }

    /**
     * 이니시스 파트너 등록/수정 성공 반영 — {@code registrationStatus=SUCCESS} + 회원의 계좌 인증 완료 표시 +
     * 회원 캐시 갱신 이벤트. 호출 사이에 대상이 사라졌으면(탈퇴 등) 조용히 건너뛴다.
     */
    @Transactional
    public void markRegistrationSuccess(Long businessAuthId, Long memberId) {
        BusinessAuth businessAuth = businessAuthPort.findById(businessAuthId).orElse(null);
        if (businessAuth == null) {
            log.info("이니시스 파트너 성공 반영 스킵 — BusinessAuth가 존재하지 않음. businessAuthId={}", businessAuthId);
            return;
        }
        businessAuth.markSuccess();
        memberPort.findById(memberId).ifPresent(member -> {
            member.completeBusinessAuth();
            memberCacheRefresher.refreshAfterCommit(member.getId());
        });
    }

    /**
     * 이니시스 파트너 호출 실패를 {@code registrationStatus=FAIL}로 즉시 커밋한다 — 호출부는 이 직후 예외를
     * 그대로 던져 outboxEventQueue 재시도/DLX로 이어지지만, FAIL만은 관리자/본인이 바로 확인할 수 있게
     * 남긴다. 호출부({@code processRegistration}/{@code processUpdate})에 바깥 트랜잭션이 없으므로
     * 예전처럼 REQUIRES_NEW로 분리할 필요가 없다.
     */
    @Transactional
    public void markFailed(Long businessAuthId) {
        businessAuthPort.findById(businessAuthId).ifPresent(BusinessAuth::markFail);
    }
}
