package com.yeogong.demo.member.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.member.business.port.BusinessAuthPort;
import com.yeogong.demo.genre.port.GenrePort;
import com.yeogong.demo.exception.PasswordChangeLockedException;
import com.yeogong.demo.exception.ResourceNotFoundException;
import com.yeogong.demo.exception.UnauthorizedException;

import com.yeogong.demo.consent.service.MemberConsentService;
import com.yeogong.demo.consent.dto.ConsentHistoryResponse;
import com.yeogong.demo.consent.dto.ConsentItemRequest;
import com.yeogong.demo.event.event.CreatorWhitelistBypassSlackEvent;
import com.yeogong.demo.inquiry.InquiryService;
import com.yeogong.demo.inquiry.InquiryType;
import com.yeogong.demo.event.event.UserDelEvent;
import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.genre.GenreUpdateRequest;
import com.yeogong.demo.mail.domain.EmailType;
import com.yeogong.demo.member.domain.AuthPurpose;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.MemberEvent;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.dto.AuthCheckResponse;
import com.yeogong.demo.member.dto.AuthVerificationRequest;
import com.yeogong.demo.member.dto.AuthVerificationResponse;
import com.yeogong.demo.member.dto.EmailChangeRequest;
import com.yeogong.demo.member.dto.MemberCreateRequest;
import com.yeogong.demo.member.dto.MemberResponse;
import com.yeogong.demo.member.dto.MemberUpdateRequest;
import com.yeogong.demo.member.dto.PasswordChangeRequest;
import com.yeogong.demo.member.dto.PasswordResetRequest;
import com.yeogong.demo.member.domain.entity.BusinessAuth;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.member.port.MemberAuthStore;
import com.yeogong.demo.security.dtos.CustomUserDetail;
import com.yeogong.demo.util.annotation.EmailVerified;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class MemberService {

    private final MemberPort memberPort;
    private final BusinessAuthPort businessAuthPort;
    private final MemberAuthStore redisUserInfoService;
    private final PasswordEncoder passwordEncoder;
    private final OutboxEventPublisher outboxEventPublisher;
    private final MemberCacheRefresher memberCacheRefresher;
    private final GenrePort genrePort;
    private final MemberWithdrawalCleanupService memberWithdrawalCleanupService;
    private final MemberStatusTransitionService memberStatusTransitionService;
    private final MemberWithdrawalEligibilityService memberWithdrawalEligibilityService;
    private final MemberConsentService memberConsentService;
    private final PerformancePort performancePort;
    private final IdentityVerificationService identityVerificationService;

    @Lazy
    @Autowired
    private InquiryService inquiryService;

    /** FcmService.sendTicketNotificationsFromMq 전용 — 주문 관련 알림 수신을 켜둔 회원 id만 골라 반환한다. */
    public Set<Long> findOrderNotificationEnabledMemberIds(List<Long> memberIds) {
        return memberPort.findOrderNotificationEnabledMemberIds(memberIds);
    }

    public Member securityMemberRead() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            return null;
        }
        CustomUserDetail customUserDetail = (CustomUserDetail) authentication.getPrincipal();
        return customUserDetail.getMember();
    }

    /**
     * 인증 선택적(optional-auth) 조회 API에서 "로그인했다면 회원 id, 아니면 null"만 필요할 때 쓴다.
     * {@link #securityMemberRead()}를 감싸 null 회원을 id로 한 번 더 풀어준다 — 비로그인이면 null.
     */
    public Long securityMemberIdOrNull() {
        Member member = securityMemberRead();
        return member != null ? member.getId() : null;
    }

    // 이메일 인증 플래그 확인·소비는 @EmailVerified(EmailVerifiedAop)가 트랜잭션 시작 전에 처리한다.
    @EmailVerified(email = "#request.email")
    @Transactional
    public MemberResponse create(MemberCreateRequest request) {
        // 요청이 서버까지 도달했는지 자체를 확인하기 위한 진단용 로그 — DB 조회/검증 이전에 찍는다.
        log.info("[회원가입] 요청 수신 - email={}", request.getEmail());
        memberPort.checkExist(request.getEmail());
        String emailDomain = request.getEmail().split("@")[1];
        String encodedPassword = passwordEncoder.encode(request.getPassword());
        // 화이트리스트 조회만 try로 감싼다 — 약관 검증의 IllegalArgumentException(필수 약관 거부)이 이
        // catch에 걸려 회원을 한 번 더 저장하지 않도록 동의 저장은 try 밖에서 한다.
        EmailWhiteList emailWhiteList;
        try {
            emailWhiteList = EmailWhiteList.checkExist(emailDomain);
        } catch (IllegalArgumentException e) {
            // 임시 — 화이트리스트에 없는 도메인도 PENDING + 관리자 승인(Inquiry) 절차 없이 바로
            // COMPLETE로 가입을 완료시킨다. 승인 절차 자체를 되살릴 때는 아래 주석을 풀고 이 블록을
            // 지우면 된다.
            // Member saved = memberPort.saveMember(
            //         request.toEntity(encodedPassword, MemberStatus.PENDING, EmailWhiteList.NONE));
            // memberConsentService.saveSignupConsents(saved, request.getConsents());
            // inquiryService.createWithWriter(
            //         saved,
            //         InquiryType.MEMBER_STATUS,
            //         saved.getId(),
            //         "CREATOR 가입 검증 요청",
            //         "해당 회원 이메일: " + saved.getEmail()
            // );
            // return new MemberResponse(saved);
            log.info("[회원가입] 화이트리스트 미등록 도메인 자동승인 - email={}", request.getEmail());
            emailWhiteList = EmailWhiteList.NONE;
            // Slack 알림은 당장 보내지 않기로 해서 주석 처리 — 다시 켤 때는 이 호출만 풀면 된다
            // (CreatorWhitelistBypassSlackEvent/OutboxEventType.CREATOR_WHITELIST_BYPASS_SLACK/
            // RabbitMqManager의 처리 분기는 그대로 남겨뒀다).
            // outboxEventPublisher.publish(OutboxEventType.CREATOR_WHITELIST_BYPASS_SLACK,
            //         new CreatorWhitelistBypassSlackEvent(
            //                 saved.getId(), saved.getNickName(), saved.getEmail(), LocalDateTime.now()));
        }
        Member saved = memberPort.saveMember(
                request.toEntity(encodedPassword, MemberStatus.COMPLETE, emailWhiteList));
        memberConsentService.saveSignupConsents(saved, request.getConsents());
        log.info("[회원가입] 가입 완료 - memberId={}, memberType={}, email={}",
                saved.getId(), saved.getMemberType(), saved.getEmail());
        return new MemberResponse(saved);
    }

    /**
     * OAuth2 회원의 사후 동의 기록, 또는 이미 가입된 회원의 마케팅 정보 수신동의 재동의/철회 공용
     * API — {@code POST /api/member/consent}. 회원가입 시 필수 항목 검증
     * ({@code MemberConsentService.saveSignupConsents})과 달리 여기서는 검증 없이 그대로 이력에
     * 추가한다.
     */
    @Transactional
    public void recordConsents(List<ConsentItemRequest> consents) {
        Member member = securityMemberRead();
        memberConsentService.recordConsents(member, consents);
    }

    public ConsentHistoryResponse getConsentHistory() {
        Long memberId = securityMemberRead().getId();
        return memberConsentService.getHistory(memberId);
    }

    // 자기 자신의 데이터 조회이므로 약관 타입별 현재 동의 상태를
    // 함께 내려준다.
    @Transactional(readOnly = true)
    public MemberResponse readMeService(){
        CustomUserDetail customUserDetail =
                (CustomUserDetail) SecurityContextHolder.getContext().getAuthentication()
                        .getPrincipal();
        // principal의 Member는 Redis 캐시 복원본이다 — 회원을 바꾸는 모든 경로가 커밋 직후
        // MemberCacheRefresher로 캐시를 즉시 갱신하므로 DB를 다시 조회하지 않는다.
        Member member = customUserDetail.getMember();
        long registeredPerformanceCount = member.getMemberType() == MemberType.CREATOR
                ? performancePort.countByMemberIdAndDeletedFalse(member.getId())
                : 0L;
        return new MemberResponse(member, memberConsentService.getHistory(member.getId()).getData(),
                registeredPerformanceCount);
    }

    @Transactional
    public MemberResponse updateMember(MemberUpdateRequest request) {
        Long id = securityMemberRead().getId();
        Member member = memberPort.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 회원"));
        member.update(request.getNickName(), request.getGender(), null, null, null);

        if (request.getProfileImageUrl() != null) {
            member.updateProfileUrl(request.getProfileImageUrl());
        }

        if (request.getOrderNotificationEnabled() != null) {
            member.updateOrderNotificationEnabled(request.getOrderNotificationEnabled());
        }

        if (request.getEmailNotificationEnabled() != null) {
            member.updateEmailNotificationEnabled(request.getEmailNotificationEnabled());
        }

        if (request.getEventBenefitPushEnabled() != null) {
            member.updateEventBenefitPushEnabled(request.getEventBenefitPushEnabled());
        }

        if (request.getName() != null || request.getPhoneNumber() != null) {
            member.changeContactInfo(request.getName(), request.getPhoneNumber());
        }

        List<GenreEntity> finalGenres = computeGenreDiff(member, request.getGenreUpdate());
        member.updateGenreAndRegion(finalGenres, request.getRegion());

        memberCacheRefresher.refreshAfterCommit(member.getId());
        return new MemberResponse(member);
    }

    /**
     * 계정 이메일 변경 — {@code MemberUpdateRequest}(PATCH /api/member/me)에는
     * email 필드가 없어 별도 API로 분리했다. 소셜 로그인 계정은 이메일이 OAuth 제공자 소유라
     * 변경 대상에서 제외한다. 호출 전에 클라이언트가 새 이메일로 {@code /mail/send}(AUTH) →
     * {@code /mail/verify}를 먼저 완료해야 하며(회원가입과 동일한 인증 메커니즘 재사용), 그 인증
     * 완료 플래그는 {@link EmailVerified}(EmailVerifiedAop)가 트랜잭션 시작 전에 원자적으로
     * 확인·소비한다.
     */
    @EmailVerified(email = "#request.newEmail")
    @Transactional
    public MemberResponse changeEmail(EmailChangeRequest request) {
        Long id = securityMemberRead().getId();
        Member member = memberPort.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 회원"));

        member.assertEmailChangeable();
        String newEmail = request.getNewEmail();
        memberPort.checkExist(newEmail);

        member.updateEmail(newEmail);
        memberCacheRefresher.refreshAfterCommit(member.getId());
        return new MemberResponse(member);
    }

    @Transactional
    public void updateMemberLoginLog(Long id){
        Member member = memberPort.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 회원"));
        member.updateLastLoginAt();
    }

    /**
     * 로그인한 본인 탈퇴만 가능(SecurityContext에서 대상을 읽음). PENDING/FROZEN/BANNED 회원은
     * 애초에 로그인이 막혀 있어 인증된 SecurityContext를 가질 수 없으므로, 여기서 별도로 "COMPLETE만
     * 탈퇴 가능" 가드를 두지 않아도 인증 계층이 이미 걸러준다.
     *
     * <p>관람 예정 티켓(창작자는 판매 중인 공연, 관람일이 남은 관객 예매까지)이 있으면 막는다 —
     * {@link MemberWithdrawalEligibilityService}가 사유와 탈퇴 가능일을 실은 예외(409)를 던진다.</p>
     *
     * <p>여기서는 DELETED 전이와 개인 데이터 삭제까지만 한다. member row 하드 삭제는 MQ 후처리
     * (RabbitMqManager.processMemberEvent)의 마지막 단계다 — 그 전까지는 DELETED 상태라 JwtAuthFilter와
     * 로그인 서비스가 이 회원을 이미 없는 회원으로 취급한다.</p>
     */
    @Transactional
    public void delete() {
        CustomUserDetail customUserDetail =
                (CustomUserDetail) SecurityContextHolder.getContext().getAuthentication()
                        .getPrincipal();
        Member member=customUserDetail.getMember();
        member=memberPort.findById(member.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Member not found"));

        memberWithdrawalEligibilityService.assertWithdrawable(member);

        memberStatusTransitionService.transition(member, MemberEvent.DELETE);
        member.clearGenreAssociations();

        // MQ 소비 시점(RabbitMqManager)에서 회원/계좌인증 여부를 다시 조회하지 않도록, 아직
        // soft-delete 전인 이 시점에 markPartnerWithdrawn 여부를 계산해 이벤트에 실어 보낸다 — 실제로 계좌
        // 인증(BusinessAuth)을 등록한 적이 있는 회원만 대상이다. 계좌 인증 행 자체는 이니시스 파트너 탈퇴 표시
        // (재등록)가 계좌번호를 다시 읽어야 해서 여기서는 soft-delete만 하고, member row와 함께 후처리 마지막에
        // 지운다(MemberWithdrawalCleanupService.purgeMember).
        List<BusinessAuth> businessAuths = businessAuthPort.findAllByMemberId(member.getId());
        boolean markPartnerWithdrawn = !businessAuths.isEmpty();
        businessAuths.forEach(BusinessAuth::softDelete);

        // fcm_token은 더 이상 member_id를 갖지 않는 순수 장부라(docs/FCM_TOKEN_SESSION_DEV.md) 여기서
        // 지울 대상이 없다 — 이 회원의 fcm 토큰 귀속은 아래 UserDelEvent를 소비하는
        // redisUserInfoService.logOutAllDevices(...)가 세션 리스트를 통째로 지우며 함께 정리한다.
        memberWithdrawalCleanupService.deletePersonalData(member.getId());
        outboxEventPublisher.publish(OutboxEventType.MEMBER_DELETE, new UserDelEvent(member.getId(), markPartnerWithdrawn));
    }

    /**
     * 본인인증 요청(IDENTITY, 기존 동작): 로그인한 memberId + identityVerificationId 를 Redis에 10분 저장 후 반환.
     */
    public AuthVerificationResponse requestAuth() {
        return requestAuth(AuthPurpose.IDENTITY);
    }

    /**
     * 본인인증 요청 — purpose로 분기한다.
     * <ul>
     *     <li>{@link AuthPurpose#IDENTITY}(기본값) — 로그인 필요, memberId 기준으로 Redis에 저장(기존 동작).</li>
     *     <li>{@link AuthPurpose#EMAIL_FIND} — 로그인 불필요, memberId가 없으므로 발급한 UUID 자체를 키로 Redis에 저장.</li>
     * </ul>
     */
    public AuthVerificationResponse requestAuth(AuthPurpose purpose) {
        AuthPurpose effectivePurpose = (purpose == null) ? AuthPurpose.IDENTITY : purpose;
        String uuid = UUID.randomUUID().toString();

        if (effectivePurpose == AuthPurpose.EMAIL_FIND) {
            redisUserInfoService.saveEmailFindVerification(uuid);
            return new AuthVerificationResponse(null, uuid);
        }

        Member member = securityMemberRead();
        if (member == null) {
            throw new UnauthorizedException("로그인이 필요합니다.");
        }
        redisUserInfoService.saveIdentityVerification(member.getId(), uuid);
        return new AuthVerificationResponse(member.getId(), uuid);
    }

    /**
     * 인증 진행 — creator를 포함한 모든 회원 유형이 동일하게 개인 본인인증(PortOne)을 거친다. creator
     * 전용 사업자/계좌 인증(정산 파트너 등록)은 이 본인인증 이후 별도 절차({@code BusinessAuthService})로
     * 분리되어 있다.
     *
     * <p>트랜잭션을 걸지 않는다 — PortOne 조회(외부 HTTP)가 DB 커넥션을 붙잡지 않도록, 실제 DB 쓰기는
     * {@link IdentityVerificationService}가 자체 트랜잭션으로 짧게 묶는다. 회원은 DB에서 다시 조회하지
     * 않고 SecurityContext의 값({@link #securityMemberRead()})을 그대로 넘긴다.</p>
     *
     * <p>{@code request.purpose()}가 {@link AuthPurpose#EMAIL_FIND}면 로그인 여부와 무관하게(비로그인 포함)
     * {@link IdentityVerificationService#findEmailByIdentity}로 처리한다.</p>
     */
    public AuthCheckResponse checkAuth(AuthVerificationRequest request) {
        if (request.purpose() == AuthPurpose.EMAIL_FIND) {
            return identityVerificationService.findEmailByIdentity(request.identityVerificationId());
        }

        Member member = securityMemberRead();
        if (member == null) {
            throw new UnauthorizedException("로그인이 필요합니다.");
        }

        identityVerificationService.verifyIdentity(member, request.identityVerificationId());
        return AuthCheckResponse.empty();
    }

    /**
     * 로그인한 회원의 비밀번호 변경 — {@link #resetPassword}와 달리 이메일 인증 절차를 거치지 않는다.
     * 이미 JWT로 본인임이 확인된 상태이므로, 그 대신 현재 비밀번호 일치 여부로 본인 확인을 대체한다.
     * 소셜 로그인 계정은 비밀번호 자체가 없어 변경 대상에서 제외한다.
     *
     * <p>{@code password}는 {@link MemberCacheRefresher}가 Redis에 캐싱하는 회원 정보에 들어가더라도
     * {@code JwtAuthFilter}를 비롯해 아무 곳에서도 그 캐시에서 읽어 쓰지 않는 값이라, 다른 필드 변경과
     * 달리 캐시 즉시 갱신({@code memberCacheRefresher.refreshAfterCommit})을 호출하지 않는다.</p>
     */
    @Transactional
    public void changePassword(PasswordChangeRequest request, String refreshToken) {
        Long id = securityMemberRead().getId();
        Member member = memberPort.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 회원"));

        member.assertPasswordChangeable();
        if (!passwordEncoder.matches(request.currentPassword(), member.getPassword())) {
            handlePasswordChangeFailure(id, refreshToken);
        }

        redisUserInfoService.resetPasswordChangeFailCount(id);
        member.updatePassword(passwordEncoder.encode(request.newPassword()));
        // 다른 기기에 남아 있는 세션을 끊는다(디자인 시안: 비밀번호 변경 후 모든 기기에서 로그아웃).
        redisUserInfoService.logOutAllDevices(member.getId());
    }

    /**
     * 현재 비밀번호 불일치 처리 — 첫 실패부터 1시간 안에 {@code RedisUserInfoService#MAX_PASSWORD_CHANGE_FAIL_COUNT}번
     * 틀리면 요청한 기기(refresh 토큰)의 세션만 지운다. 로그인 실패와 달리 계정은 동결하지 않는다 — 이미 로그인한
     * 기기에서의 시도라, 그 기기만 다시 로그인하게 만들면 충분하다. 다른 기기의 세션은 그대로 둔다.
     *
     * <p>세션을 지워도 이미 발급된 access 토큰은 만료(1일)까지 유효하다 — 클라이언트가 401 응답을 받고 토큰을
     * 버리는 것에 기댄다. refresh 토큰을 못 받은 경우(구버전 앱)는 지울 세션을 특정할 수 없어 횟수만 초기화하고
     * 같은 응답을 준다.</p>
     */
    private void handlePasswordChangeFailure(Long memberId, String refreshToken) {
        Long failCount = redisUserInfoService.incrementPasswordChangeFailCount(memberId);
        if (failCount == 0) {
            if (refreshToken != null) {
                redisUserInfoService.logOutSession(memberId, refreshToken);
            }
            throw new PasswordChangeLockedException("현재 비밀번호를 "
                    + MemberAuthStore.MAX_PASSWORD_CHANGE_FAIL_COUNT + "회 잘못 입력해 로그아웃되었습니다. 다시 로그인해주세요");
        }
        long remaining = MemberAuthStore.MAX_PASSWORD_CHANGE_FAIL_COUNT - failCount;
        throw new IllegalArgumentException("현재 비밀번호가 일치하지 않습니다. " + remaining + "회 남았습니다");
    }

    /**
     * 비밀번호 재설정 — 사전에 POST /mail/send(인증 코드 발송) → POST /mail/verify(인증,
     * forPasswordReset=true)로 같은 이메일의 "비밀번호 재설정 전용" 인증 완료 플래그를 만들어 둬야
     * 호출할 수 있다. 그 플래그는 {@link EmailVerified}(EmailVerifiedAop)가 트랜잭션 시작 전에
     * 원자적으로 확인·소비한다({@link #changeEmail}과 동일한 방식이지만, passwordReset=true라
     * 회원가입/이메일 변경이 공유하는 플래그가 아니라 별도 네임스페이스를 본다 — 다른 목적으로 받은
     * 인증 완료 상태로 비밀번호를 바꿀 수 없다). 예전엔 서버가 임시 비밀번호를 생성해 메일로 보냈는데,
     * 지금은 사용자가 입력한 새 비밀번호를 그 자리에서 바로 저장한다 — 임시 비밀번호 메일 발송
     * 자체가 없어져 커밋 후 메일 발송 실패로 인한 유실 가능성도 함께 없어졌다.
     *
     * <p>{@link #changePassword}와 같은 이유로 캐시 즉시 갱신을 호출하지 않는다 — password는 Redis
     * 회원 정보 캐시에 들어가더라도 그 캐시를 읽는 쪽에서 실제로 쓰지 않는 필드다.</p>
     */
    @EmailVerified(email = "#request.email", passwordReset = true)
    @Transactional
    public void resetPassword(PasswordResetRequest request) {
        Member member = memberPort.findByEmail(request.email())
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 회원"));
        member.assertPasswordResettable();
        member.updatePassword(passwordEncoder.encode(request.newPassword()));
        // 비밀번호를 모르는 사람이 만든 세션일 수 있으므로 기존 모든 기기를 로그아웃시킨다(디자인 시안: 변경 후 전체 로그아웃).
        redisUserInfoService.logOutAllDevices(member.getId());
    }

    /**
     * 현재 장르에서 deleteGenres를 제거하고 addGenres를 추가한 최종 목록을 반환한다.
     * genreUpdate가 null이면 기존 장르를 그대로 유지한다.
     * 최종 장르 수가 3개를 초과하면 예외를 던진다.
     */
    private List<GenreEntity> computeGenreDiff(Member member, GenreUpdateRequest request) {
        if (request == null) {
            return member.getGenreAssociations().stream()
                    .map(ga -> ga.getGenre())
                    .toList();
        }

        Set<GenreType> toDelete = new HashSet<>(request.safeDeleteGenres());

        List<GenreEntity> remaining = member.getGenreAssociations().stream()
                .filter(ga -> !toDelete.contains(ga.getGenre().getGenreType()))
                .map(ga -> ga.getGenre())
                .toList();

        Set<GenreType> remainingTypes = new HashSet<>();
        remaining.forEach(g -> remainingTypes.add(g.getGenreType()));

        List<GenreEntity> toAdd = request.safeAddGenres().stream()
                .filter(type -> !remainingTypes.contains(type))
                .map(type -> genrePort.findByGenreType(type)
                        .orElseThrow(() -> new RuntimeException("Genre not initialized: " + type)))
                .toList();

        int total = remaining.size() + toAdd.size();
        if (total > 3) {
            throw new IllegalArgumentException(
                    "관심 장르는 최대 3개까지 선택할 수 있습니다. 요청 결과: " + total + "개");
        }

        List<GenreEntity> result = new ArrayList<>(remaining);
        result.addAll(toAdd);
        return result;
    }
}
