package com.yeogong.demo.member.service;

import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.member.business.port.BusinessAuthPort;
import com.yeogong.demo.event.event.BusinessAuthPartnerContactSyncEvent;
import com.yeogong.demo.exception.NonMemberException;
import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.dto.AuthCheckResponse;
import com.yeogong.demo.member.dto.IdentityVerificationResponse;
import com.yeogong.demo.member.dto.VerifiedCustomer;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.member.port.IdentityVerificationClient;
import com.yeogong.demo.member.port.MemberAuthStore;
import com.yeogong.demo.util.CiHashUtil;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * PortOne 본인인증 결과 확인 — {@code MemberService#checkAuth}가 위임한다(예전엔 MemberService의
 * private 메서드였다).
 *
 * <p>트랜잭션 경계를 DB 쓰기에만 좁혀 둔다: Redis 세션 소비, PortOne 조회(외부 HTTP), CI 중복/계좌
 * 인증 존재 여부 같은 단건 읽기, 응답 파싱은 전부 트랜잭션 밖에서 끝내고, 회원 갱신과 outbox 적재만
 * {@link #applyVerifiedIdentity}의 짧은 트랜잭션 하나로 묶는다 — 예전엔 PortOne 응답을 기다리는 동안
 * DB 커넥션을 붙잡고 있었다.</p>
 */
@Service
@RequiredArgsConstructor
public class IdentityVerificationService {

    private final MemberPort memberPort;
    private final BusinessAuthPort businessAuthPort;
    private final MemberAuthStore redisUserInfoService;
    private final OutboxEventPublisher outboxEventPublisher;
    private final MemberCacheRefresher memberCacheRefresher;
    private final IdentityVerificationClient identityVerificationClient;
    private final CiHashUtil ciHashUtil;

    // applyVerifiedIdentity()의 @Transactional을 적용시키기 위한 self-injection — 같은 빈 안에서
    // this.applyVerifiedIdentity(...)로 직접 호출하면 프록시를 우회해 트랜잭션이 걸리지 않는다.
    @Lazy
    @Autowired
    private IdentityVerificationService self;

    /**
     * 이메일 찾기 — 로그인 없이 발급받은 identityVerificationId로 PortOne 본인인증 결과를 조회하고,
     * verifiedCustomer의 CI를 해시해 일치하는 회원을 찾아 그 이메일을 돌려준다.
     * {@link #verifyIdentity}와 달리 회원 정보를 갱신하지 않고 조회만 하므로 트랜잭션이 없다.
     */
    public AuthCheckResponse findEmailByIdentity(String identityVerificationId) {
        if (identityVerificationId == null) {
            throw new IllegalArgumentException("이메일 찾기에는 identityVerificationId가 필요합니다.");
        }

        boolean valid = redisUserInfoService.getAndDeleteEmailFindVerification(identityVerificationId);
        if (!valid) {
            throw new IllegalArgumentException("인증 정보가 없거나 만료되었습니다.");
        }

        VerifiedCustomer vc = fetchVerifiedResponse(identityVerificationId).verifiedCustomer();
        if (vc == null || vc.ci() == null) {
            throw new IllegalArgumentException("본인인증 정보에서 CI를 확인할 수 없습니다.");
        }

        String ciHash = ciHashUtil.hash(vc.ci());
        Member member = memberPort.findByCiHash(ciHash)
                .orElseThrow(() -> new NonMemberException("일치하는 회원 정보를 찾을 수 없습니다."));

        return new AuthCheckResponse(member.getEmail());
    }

    /**
     * 개인 회원 본인인증: Redis에서 저장된 uuid 조회+삭제(원자적) → PortOne API 검증 → 회원 정보
     * 업데이트. 이미 본인인증을 마친 회원이 다시 호출하는 것(전화번호·실명 등 정보 변경에 따른 재인증)도
     * 동일 경로로 처리한다 — {@code MemberAdvanceRepository#checkDuplicateCi}가 본인 자신의 기존
     * ciHash는 중복에서 제외하므로, CI가 바뀌지 않은 재인증도 막히지 않는다.
     *
     * <p>{@code member}는 호출부가 {@code MemberService#securityMemberRead()}로 얻은 SecurityContext의
     * 회원(JwtAuthFilter가 Redis 캐시에서 복원한 detached 엔티티)을 그대로 쓴다 — DB에서 다시 조회하지
     * 않는다. 이전 실명/전화번호 비교도 이 값 기준이다. 캐시는 MEMBER_UPDATE 이벤트마다
     * {@code MemberCacheRefresher}가 커밋 직후 갱신되므로 비교 기준으로 충분하다. 도메인 메서드
     * ({@code updateVerificationInfo}/{@code resetBusinessAuthCompleted})는 이 detached 객체에 메모리상으로만
     * 적용해 결과 값을 계산하고, 실제 DB 반영은 {@link #applyVerifiedIdentity}가 벌크 UPDATE로 한다.</p>
     *
     * <p>재인증으로 실명이 이전과 달라지면 {@code Member.businessAuthCompleted}를 다시 {@code false}로
     * 되돌린다 — 계좌 인증(BusinessAuth)의 예금주명은 항상 그 시점의 실명을 그대로 쓰므로, 실명이 바뀌면
     * 기존 계좌 인증이 낡은 값이 되어 재제출이 필요하기 때문이다. 이 재제출 흐름은 완료 시점에 그때그때의
     * {@code Member.phoneNumber}를 읽어 정산 파트너에 반영하므로, 실명과 전화번호가 함께 바뀌어도 별도
     * 처리가 필요 없다.</p>
     *
     * <p>실명은 그대로인데 전화번호만 바뀌면 계좌 인증 재검증까지는 필요 없다 — 대신
     * {@link BusinessAuthPartnerContactSyncEvent}를 outbox에 적재해 커밋 이후 비동기로 정산 파트너
     * 연락처만 재동기화한다({@code BusinessAuthService#resyncPartnerContactInfo} 참고). 아직 계좌 인증을
     * 등록한 적이 없는 회원이면 재동기화할 대상이 없으므로 발행하지 않는다.</p>
     */
    public void verifyIdentity(Member member, String identityVerificationId) {
        if (identityVerificationId == null) {
            throw new IllegalArgumentException("본인인증에는 identityVerificationId가 필요합니다.");
        }

        String stored = redisUserInfoService.getAndDeleteIdentityVerification(member.getId());
        if (stored == null || !stored.equals(identityVerificationId)) {
            throw new IllegalArgumentException("인증 정보가 없거나 일치하지 않습니다.");
        }

        VerifiedCustomer vc = fetchVerifiedResponse(identityVerificationId).verifiedCustomer();
        if (vc == null) {
            return;
        }

        String ciHash = (vc.ci() != null) ? ciHashUtil.hash(vc.ci()) : null;
        if (ciHash != null) {
            memberPort.checkDuplicateCi(ciHash, member.getId());
        }

        String[] dateParts = vc.birthDate().split("-");
        Integer year = Integer.parseInt(dateParts[0]);
        Integer month = Integer.parseInt(dateParts[1]);
        Integer day = Integer.parseInt(dateParts[2]);
        Gender gender = toGender(vc.gender());

        String previousName = member.getName();
        String previousPhoneNumber = member.getPhoneNumber();
        boolean nameChanged = previousName != null && vc.name() != null && !previousName.equals(vc.name());
        // 실명이 바뀌면 계좌 인증 재검증 흐름이 최신 전화번호까지 함께 반영하므로, 연락처 재동기화는
        // 실명이 그대로인 경우에만 판단한다(계좌 인증 존재 여부 조회도 그때만 한다).
        boolean partnerContactSyncRequired = !nameChanged
                && previousPhoneNumber != null && vc.phoneNumber() != null
                && !previousPhoneNumber.equals(vc.phoneNumber())
                && businessAuthPort.findByMemberIdAndDeletedFalse(member.getId()).isPresent();

        member.updateVerificationInfo(vc.phoneNumber(), vc.name(), year, month, day, gender, ciHash);
        boolean businessAuthReset = false;
        if (nameChanged) {
            // 도메인 메서드가 실제로 값을 뒤집었을 때만 DB에 반영한다 — Member.resetBusinessAuthCompleted는
            // 임시 조치로 지금은 no-op이고, 캐시 값이 이미 false인데 그대로 쓰면 DB의 최신 값을 덮어쓸 수 있다.
            boolean completedBefore = Boolean.TRUE.equals(member.getBusinessAuthCompleted());
            member.resetBusinessAuthCompleted();
            businessAuthReset = completedBefore && !Boolean.TRUE.equals(member.getBusinessAuthCompleted());
        }

        self.applyVerifiedIdentity(member, businessAuthReset, partnerContactSyncRequired);
    }

    /**
     * {@link #verifyIdentity}가 트랜잭션 밖에서 계산을 끝낸 결과를 한 트랜잭션에서 반영한다 — 회원 인증
     * 정보 벌크 UPDATE, (필요 시) businessAuthCompleted 초기화, outbox 적재.
     */
    @Transactional
    public void applyVerifiedIdentity(Member member, boolean businessAuthReset, boolean partnerContactSyncRequired) {
        memberPort.updateVerificationInfo(member);
        if (businessAuthReset) {
            memberPort.resetBusinessAuthCompleted(member.getId());
        }
        if (partnerContactSyncRequired) {
            outboxEventPublisher.publish(OutboxEventType.PLATFORM_PARTNER_CONTACT_SYNC,
                    new BusinessAuthPartnerContactSyncEvent(member.getId()));
        }
        // 본인인증은 응답 즉시 후속 API(내 정보 조회 등)가 뒤따르므로, outbox(CDC)를 거치지 않고
        // 커밋 직후 Redis 캐시를 바로 갱신한다(MemberCacheRefresher).
        memberCacheRefresher.refreshAfterCommit(member.getId());
    }

    private IdentityVerificationResponse fetchVerifiedResponse(String identityVerificationId) {
        IdentityVerificationResponse response = identityVerificationClient.fetch(identityVerificationId);
        if (response == null || !"VERIFIED".equals(response.status())) {
            throw new IllegalArgumentException("인증되지않았습니다");
        }
        return response;
    }

    private Gender toGender(String gender) {
        if (gender == null) {
            return Gender.NONE;
        }
        return switch (gender.toUpperCase()) {
            case "MALE" -> Gender.MALE;
            case "FEMALE" -> Gender.FEMALE;
            default -> Gender.NONE;
        };
    }
}
