package com.yeogong.demo.member.business.service;

import com.yeogong.demo.member.business.PartnerFieldRules;
import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.member.business.port.BusinessAuthPort;
import com.yeogong.demo.member.service.MemberCacheRefresher;
import com.yeogong.demo.exception.AccessForbiddenException;
import com.yeogong.demo.exception.ResourceConflictException;
import com.yeogong.demo.exception.ResourceNotFoundException;
import com.yeogong.demo.exception.UnauthorizedException;

import com.yeogong.demo.member.business.dto.BusinessAuthRequest;
import com.yeogong.demo.member.business.dto.BusinessAuthSubmitResult;
import com.yeogong.demo.member.business.dto.PendingAccountVerification;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.BusinessAuth;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.dto.BusinessAuthSummary;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.member.business.port.AccountHolderCheckClient;
import com.yeogong.demo.member.business.port.PlatformPartnerClient;
import com.yeogong.demo.member.business.port.AccountVerificationStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;

/**
 * creator 전용 계좌/파트너 인증 — 본인인증(개인, {@code MemberService#checkAuth})과는 분리된 별도 절차다.
 * {@code MemberType.CREATOR}이기만 하면 대학교 이메일(EmailWhiteList) 가입 여부와 무관하게 동일한 절차를
 * 탄다 — creator 전체가 계좌 등록 대상이다.
 *
 * <p><b>2단계 플로우(STEP1~2 제출 → STEP3~4 확인)</b> — KG이니시스 계좌인증서비스(acctchk,
 * https://manual.inicis.com/sa/acctchk.html)를 거쳐야 실제로 저장/파트너 등록이 반영된다. 이 백엔드가
 * 담당하는 범위는 STEP3(결과조회 요청)/STEP4(결과조회 응답)뿐이다 — STEP1(계좌인증 요청 팝업)/
 * STEP2(팝업 인증 진행·결과 수신)는 프론트엔드/앱이 자체적으로 처리한다:</p>
 * <ol>
 *     <li>{@link #initiateSubmit}/{@link #initiateUpdate} — creator가 계좌번호/은행코드/파트너명을
 *     제출하면, 그 값을 즉시 저장하지 않고 {@code AccountVerificationRedisService}에 대기 세션으로
 *     저장한 뒤 mTxid만 반환한다. 프론트엔드가 이 mTxid를 그대로 이니시스 STEP1 요청의 가맹점
 *     트랜잭션 ID로 써서 팝업 인증을 진행한다. 단, 계좌번호·은행코드가 기존과 동일하면(파트너명만
 *     변경 등) 재인증 없이 이 자리에서 즉시 반영한다(기존 로직과 동일한 트레이드오프, {@link
 *     #initiateUpdate}의 {@code accountInfoUnchanged} 분기 참고).</li>
 *     <li>{@link #confirmVerification} — 프론트엔드가 STEP2 결과(authReqUrl/txid)를 받으면 같은
 *     mTxid와 함께 {@code POST /api/business-auth/verification/confirm}으로 우리 서버에 전달한다.
 *     대기 세션을 Redis에서 원자적으로 소비(GET+DEL)하고, 이니시스 STEP3/4(서버-서버 결과조회)로
 *     최종 확인한 뒤에야 {@code BusinessAuth}를 저장/갱신하고, 이니시스 AML 파트너 등록/수정은
 *     outbox({@code PLATFORM_PARTNER_REGISTER}/{@code PLATFORM_PARTNER_UPDATE})로 위임한다 — 실제
 *     호출은 커밋 이후 {@link #processRegistration}/{@link #processUpdate}가 한다.</li>
 * </ol>
 *
 * <p>예금주명은 요청으로 받지 않는다 — 본인인증에서 검증된 실명({@code Member.name})을 그대로 계좌
 * 소유주로 쓴다. 타인 명의 계좌를 요청 필드로 흉내 낼 방법 자체를 없앤 것이며, {@code Member.name}이
 * 없다는 것은 본인인증 미완료를 의미하므로 계좌 인증을 진행할 수 없다. 이니시스 계좌인증(STEP1
 * flgFixedUser=Y — 프론트엔드가 구성)이 바로 이 실명과 계좌·은행코드·생년월일이 실제로 일치하는지를
 * 확인해준다 — PortOne {@code AccountClient}가 하던 "계좌 실소유주 확인"을 대체한다(미확정 가정값은
 * {@code docs/BUSINESS_AUTH_ACCOUNT_VERIFICATION_DEV.md} 참고).</p>
 *
 * <p>{@link #initiateSubmit}/{@link #initiateUpdate}/{@link #confirmVerification}가 이 2단계 플로우의
 * 유일한 진입점이다 — PortOne 단일 단계 등록/수정(구 {@code submit}/{@code update})은 이 acctchk
 * 흐름으로 완전히 대체되며 더 이상 쓰지 않는다. 그 구버전이 쓰던 outbox 소비 경로
 * ({@link #processRegistration}/{@link #processUpdate})는 이제 {@link #confirmVerification}이 다시
 * 발행해 그대로 재사용한다 — 파트너 정보등록은 이니시스 쪽에서 upsert라 같은 요청이 중복 처리돼도
 * 문제가 없으므로, 트랜잭션 안에서 동기 호출하던 것을 커밋 이후 비동기 소비로 옮겼다.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class BusinessAuthService {

    /** 정산 파트너(상호)명 최대 바이트(UTF-8) 길이. */
    private static final int MAX_PARTNER_NAME_BYTES = 50;

    private final MemberService memberService;
    private final MemberPort memberPort;
    private final BusinessAuthPort businessAuthPort;
    private final PlatformPartnerClient platformPartnerClientService;
    private final AccountHolderCheckClient iniAcctChkClient;
    private final AccountVerificationStore accountVerificationRedisService;
    private final MemberCacheRefresher memberCacheRefresher;
    private final BusinessAuthWriteService businessAuthWriteService;

    /** {@link #confirmVerification}의 처리 결과. */
    public enum CompletionResult {
        SUCCESS, FAILED, EXPIRED_OR_DUPLICATE
    }

    /**
     * 신규 계좌 인증 제출 — 이미 등록된 회원이면 예외를 던진다. 재등록(이미 등록된 계좌 인증을 다시
     * 제출하는 것)은 오직 {@link #initiateUpdate}(PATCH) 경로에서만 허용한다 — 예전에는 신규 제출
     * API(POST)가 이미 등록된 회원을 만나면 예외 대신 조용히 update로 위임했지만, 그러면 POST/PATCH
     * 두 API가 사실상 같은 일을 하게 되어 "신규 등록"과 "수정"의 경계가 모호해진다. 클라이언트가 신규
     * 제출을 실수로 재호출하는 경우까지 포함해, 재등록 요청은 전부 PATCH를 쓰도록 강제한다.
     */
    @Transactional
    public BusinessAuthSubmitResult initiateSubmit(BusinessAuthRequest request) {
        Member member = requireCurrentCreator();
        validatePartnerName(request.partnerName());

        if (businessAuthPort.existsByMemberId(member.getId())) {
            throw new ResourceConflictException(
                    "이미 등록된 계좌 인증이 있습니다. 수정은 PATCH /api/business-auth를 이용해주세요.");
        }
        validatePartnerFields(member, request);

        String mTxid = initiate(member, request, false);
        return BusinessAuthSubmitResult.verificationRequired(mTxid);
    }

    /**
     * 계좌 인증 수정 — 계좌번호·은행코드가 전부 기존과 동일하면({@code accountInfoUnchanged}) 재인증 없이
     * 이 자리에서 즉시 반영한다. partnerName(정산 파트너 상호명)만 바뀌는 경우는 이 판단에 포함하지
     * 않으므로, 그 값만 바뀌면 이니시스 쪽 파트너명은 갱신되지 않는다(허용된 트레이드오프, 기존 로직과
     * 동일). {@code Member.businessAuthCompleted}가 {@code false}면(재인증으로 실명이 바뀐 케이스,
     * {@code IdentityVerificationService#verifyIdentity}가 리셋) 계좌·은행코드가 그대로여도 변경된 것으로 취급해
     * 재인증을 강제한다.
     */
    @Transactional
    public BusinessAuthSubmitResult initiateUpdate(BusinessAuthRequest request) {
        Member member = requireCurrentCreator();
        return initiateUpdateInternal(member, request);
    }

    private BusinessAuthSubmitResult initiateUpdateInternal(Member member, BusinessAuthRequest request) {
        validatePartnerName(request.partnerName());
        validatePartnerFields(member, request);
        String accountHolderName = member.verifiedName();
        BusinessAuth businessAuth = businessAuthPort.findByMemberIdAndDeletedFalse(member.getId())
                .orElseThrow(() -> new ResourceNotFoundException("등록된 계좌 인증이 없어 수정할 수 없습니다."));

        boolean nameChangedSinceLastAuth = !member.getBusinessAuthCompleted();
        boolean accountInfoUnchanged = !nameChangedSinceLastAuth
                && request.accountNumber().equals(businessAuth.getAccountNumber())
                && request.bankCode() == businessAuth.getBankCode();
        if (accountInfoUnchanged) {
            // 계좌/은행코드 변경이 없어 이니시스 재인증을 생략하는 경로 — DB 반영만 즉시 수행한다.
            // 호출부(initiateSubmit/initiateUpdate)가 이미 @Transactional이므로 별도 트랜잭션 경계를
            // 두지 않는다(같은 빈 안에서의 self-invocation은 @Transactional이 적용되지 않는다).
            businessAuth.update(request.accountNumber(), request.bankCode());
            // PortOne 재검증이 필요 없는 이 경로에서는 계좌 정보와 함께 partnerName도 이 자리에서 바로
            // 최신화한다 — GET 응답이 낡은 상호명을 보여주지 않도록. 재인증이 필요한 경로는
            // 계좌 정보 자체가 confirmVerification 시점까지 커밋되지 않으므로, partnerName도 그때
            // applyVerifiedPartner()에서 함께 반영한다(여기서 미리 반영하면 계좌 정보만 미확정인 채
            // partnerName만 앞서 바뀌는 상태가 된다).
            businessAuth.updatePartnerName(request.partnerName());
            member.completeBusinessAuth();
            memberCacheRefresher.refreshAfterCommit(member.getId());
            return BusinessAuthSubmitResult.completed(BusinessAuthSummary.from(businessAuth, accountHolderName));
        }

        String mTxid = initiate(member, request, true);
        return BusinessAuthSubmitResult.verificationRequired(mTxid);
    }

    /**
     * STEP1~2(프론트엔드/앱이 자체 처리)에 앞서 대기 세션만 Redis에 저장하고 mTxid를 발급한다 —
     * {@code TicketOrderCacheService}의 {@code order:purchase:{paymentId}} 패턴(서버가 세션 id를
     * 생성해 Redis에 저장하고, 나중에 원자적 GET+DEL로 소비)을 그대로 모방했다.
     */
    private String initiate(Member member, BusinessAuthRequest request, boolean isUpdate) {
        String accountHolderName = member.verifiedName();
        String birthDate = member.verifiedBirthDateYyyyMmDd();

        String mTxid = generateMTxid();
        accountVerificationRedisService.save(mTxid, new PendingAccountVerification(
                member.getId(), request.accountNumber(), request.bankCode(), request.partnerName(),
                accountHolderName, birthDate, isUpdate));
        return mTxid;
    }

    /**
     * 프론트엔드/앱이 이니시스 STEP1~2를 자체적으로 끝낸 뒤 STEP2 결과(authReqUrl/txid)를 넘기면 호출된다
     * ({@code BusinessAuthController}). 대기 세션을 Redis에서 원자적으로 소비하므로 같은 mTxid로 두 번
     * 호출되면 두 번째는 {@link CompletionResult#EXPIRED_OR_DUPLICATE}가 된다. 대기 세션의 memberId가
     * 현재 로그인한 회원과 다르면(타인의 mTxid를 잘못 넘긴 경우) {@link CompletionResult#FAILED}로
     * 막는다.
     *
     * @param mTxid      STEP1~2 제출 시 발급했던 값
     * @param authReqUrl STEP2 응답의 authReqUrl — STEP3 호출에 그대로 쓰인다
     * @param txid       STEP2 응답의 txid — STEP3 호출에 그대로 쓰인다
     *
     * <p>메서드 전체에는 트랜잭션을 걸지 않는다 — 회원 조회(리포지토리 기본 readOnly), Redis 세션 소비,
     * 이니시스 STEP3/4 결과조회(외부 HTTP)는 DB 쓰기와 무관해 트랜잭션 밖에서 끝내고, 저장/갱신 + outbox
     * 적재만 {@link BusinessAuthWriteService#applyVerifiedPartner}의 트랜잭션으로 묶는다.</p>
     */
    public CompletionResult confirmVerification(String mTxid, String authReqUrl, String txid) {
        Member member = requireCurrentCreator();

        Optional<PendingAccountVerification> pendingOptional = accountVerificationRedisService.getAndDelete(mTxid);
        if (pendingOptional.isEmpty()) {
            log.warn("[BusinessAuthService] 계좌 인증 대기 세션을 찾지 못함(만료 또는 중복 요청) — mTxid={}", mTxid);
            return CompletionResult.EXPIRED_OR_DUPLICATE;
        }
        PendingAccountVerification pending = pendingOptional.get();

        if (!pending.memberId().equals(member.getId())) {
            log.warn("[BusinessAuthService] 계좌 인증 대기 세션의 회원과 요청 회원이 다름 — mTxid={}, "
                    + "pendingMemberId={}, requestMemberId={}", mTxid, pending.memberId(), member.getId());
            return CompletionResult.FAILED;
        }

        AccountHolderCheckClient.Step4Result result = iniAcctChkClient.queryResult(authReqUrl, txid);
        if (!iniAcctChkClient.isSuccess(result)) {
            log.warn("[BusinessAuthService] 계좌 인증 결과조회(STEP3/4) 실패 — mTxid={}, memberId={}, "
                            + "resultCode={}, resultMsg={}",
                    mTxid, pending.memberId(), result.resultCode(), result.resultMsg());
            return CompletionResult.FAILED;
        }

        businessAuthWriteService.applyVerifiedPartner(member.getId(), pending);
        return CompletionResult.SUCCESS;
    }

    /**
     * 본인인증 재인증으로 전화번호만 바뀐 경우(실명은 그대로) 이미 등록된 정산 파트너("정보등록")의
     * 연락처(noTel)만 최신 값으로 재동기화한다 — 계좌번호·은행코드·예금주명이 전부 그대로라 acctchk
     * 재인증(STEP1~4)까지는 필요 없다. {@code OutboxEventType.PLATFORM_PARTNER_CONTACT_SYNC}로
     * 발행된 {@code BusinessAuthPartnerContactSyncEvent}를 {@code RabbitMqManager.processByType}이
     * outboxEventQueue 소비 중 커밋 이후 비동기로 호출한다({@code IdentityVerificationService#verifyIdentity} 참고).
     *
     * <p>이벤트 발행 시점과 소비 시점 사이에 회원이 탈퇴하는 등 대상이 사라졌으면 조용히 넘어간다 —
     * 이 재동기화는 부가적인 정보 갱신일 뿐이라 경쟁 상황을 오류로 취급할 이유가 없다.</p>
     *
     * <p>트랜잭션을 걸지 않는다 — DB 작업은 회원/계좌 인증 단건 조회뿐이라(리포지토리 기본 readOnly)
     * 이니시스 호출 동안 커넥션을 붙잡을 이유가 없다.</p>
     */
    public void resyncPartnerContactInfo(Long memberId) {
        Member member = memberPort.findById(memberId).orElse(null);
        if (member == null) {
            log.warn("[BusinessAuthService] 파트너 연락처 재동기화 대상 회원을 찾지 못함 — memberId={}", memberId);
            return;
        }
        BusinessAuth businessAuth = businessAuthPort.findByMemberIdAndDeletedFalse(memberId).orElse(null);
        if (businessAuth == null) {
            log.warn("[BusinessAuthService] 파트너 연락처 재동기화 대상 계좌 인증을 찾지 못함 — memberId={}", memberId);
            return;
        }

        PlatformPartnerClient.PartnerRequest partnerRequest = PlatformPartnerClient.PartnerRequest.builder()
                .birthDate(member.verifiedBirthDateYyyyMmDd())
                .accountNumber(businessAuth.getAccountNumber())
                .accountHolderName(member.verifiedName())
                .partnerName(businessAuth.getPartnerName())
                .bankCode(businessAuth.getBankCode())
                .build();
        platformPartnerClientService.updatePartner(member, partnerRequest);
    }

    /**
     * <b>연동 테스트 전용(임시)</b> — 인증 없는 정산 연동 테스트 경로({@code SettlementTransferTestController})가 쓴다. 계좌인증
     * (acctchk) STEP1~4만 건너뛰고, 그 뒤 흐름은 실제 계좌 인증 확인({@link #confirmVerification})과 똑같이 탄다 —
     * {@link BusinessAuthWriteService#applyVerifiedPartner}가 BusinessAuth를 저장/갱신하고 정보등록 outbox를 적재하면, outbox
     * 소비가 이니시스 정보등록(INS/UPD 재시도 포함)과 결과 반영(SUCCESS/FAIL)을 한다. 이미 BusinessAuth가 있으면 수정으로 처리한다.
     *
     * <p>계좌인증이 계약/심사 사정으로 막혀 있어(IniServiceAvailabilityGuard) 지급요청 테스트에 필요한 정보등록을 앱에서 할 수
     * 없어서 둔 우회로다. 계좌 실소유주 확인을 건너뛰므로 예금주명은 회원의 본인인증 실명을 그대로 믿는다. 연동 테스트가
     * 끝나면 테스트 경로와 함께 지운다.</p>
     */
    public BusinessAuthSummary registerPartnerSkippingAccountVerificationForTest(Long memberId, BusinessAuthRequest request) {
        Member member = memberPort.findById(memberId)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 회원입니다. memberId=" + memberId));
        if (member.getMemberType() != MemberType.CREATOR) {
            throw new AccessForbiddenException("정보등록은 creator만 할 수 있습니다. memberId=" + memberId);
        }
        validatePartnerName(request.partnerName());
        validatePartnerFields(member, request);

        boolean isUpdate = businessAuthPort.findByMemberIdAndDeletedFalse(memberId).isPresent();
        businessAuthWriteService.applyVerifiedPartner(memberId, new PendingAccountVerification(
                memberId, request.accountNumber(), request.bankCode(), request.partnerName(),
                member.verifiedName(), member.verifiedBirthDateYyyyMmDd(), isUpdate));
        log.warn("[BusinessAuthService] 연동 테스트 — 계좌인증 없이 정보등록 요청 적재. memberId={}, isUpdate={}", memberId, isUpdate);
        return getPartnerSummaryForTest(memberId);
    }

    /** <b>연동 테스트 전용(임시)</b> — 회원의 계좌 인증(정보등록 진행 상태 포함). 없으면 null. */
    public BusinessAuthSummary getPartnerSummaryForTest(Long memberId) {
        Member member = memberPort.findById(memberId)
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 회원입니다. memberId=" + memberId));
        return businessAuthPort.findByMemberIdAndDeletedFalse(memberId)
                .map(businessAuth -> BusinessAuthSummary.from(businessAuth, member.getName()))
                .orElse(null);
    }

    /** 내 계좌 인증 조회 — 등록된 적이 없으면 {@code null}을 반환한다(아직 미등록 상태를 오류로 취급하지 않음). */
    public BusinessAuthSummary getMine() {
        Member member = requireCurrentCreator();
        return businessAuthPort.findByMemberIdAndDeletedFalse(member.getId())
                .map(businessAuth -> BusinessAuthSummary.from(businessAuth, member.getName()))
                .orElse(null);
    }

    // ════════════════════════════════════════════════════════════════════
    //  파트너 등록/수정 outbox 소비 로직(RabbitMqManager.processByType) — confirmVerification이
    //  커밋과 함께 적재한 PLATFORM_PARTNER_REGISTER/UPDATE를 커밋 이후 처리한다. 메서드 자체엔
    //  트랜잭션이 없다 — 조회는 리포지토리 기본 readOnly, 이니시스 호출은 트랜잭션 밖, 결과 반영
    //  (SUCCESS/FAIL)만 BusinessAuthWriteService의 짧은 트랜잭션으로 처리한다.
    // ════════════════════════════════════════════════════════════════════

    /** PLATFORM_PARTNER_REGISTER 이벤트 처리 — 이니시스 AML 신규 파트너 등록. */
    public void processRegistration(Long businessAuthId, Long memberId, String partnerName) {
        processPartnerCall(businessAuthId, memberId, partnerName, true);
    }

    /** PLATFORM_PARTNER_UPDATE 이벤트 처리 — 이니시스 AML 기존 파트너 정보 수정. */
    public void processUpdate(Long businessAuthId, Long memberId, String partnerName) {
        processPartnerCall(businessAuthId, memberId, partnerName, false);
    }

    // businessAuthId/memberId 둘 다 재조회한다 — 이 메서드가 커밋된 시점과 실제로 실행되는 시점 사이에
    // 시간차가 있어(outbox → CDC → RabbitMQ), 그 사이 BusinessAuth가 삭제되거나(회원 탈퇴) Member가
    // 사라졌을 수 있다. 둘 다 조용히 스킵한다 — 대상이 이미 없어진 상황을 예외로 취급해 재시도를
    // 반복시킬 이유가 없다.
    private void processPartnerCall(Long businessAuthId, Long memberId, String partnerName,
                                            boolean isNewRegistration) {
        BusinessAuth businessAuth = businessAuthPort.findById(businessAuthId).orElse(null);
        if (businessAuth == null || Boolean.TRUE.equals(businessAuth.getDeleted())) {
            log.info("이니시스 파트너 {} 스킵 — BusinessAuth가 이미 삭제되었거나 존재하지 않음. businessAuthId={}",
                    isNewRegistration ? "등록" : "수정", businessAuthId);
            return;
        }
        Member member = memberPort.findById(memberId).orElse(null);
        if (member == null) {
            log.info("이니시스 파트너 {} 스킵 — 회원이 이미 삭제됨. memberId={}",
                    isNewRegistration ? "등록" : "수정", memberId);
            return;
        }

        String accountHolderName = member.verifiedName();
        String birthDate = member.verifiedBirthDateYyyyMmDd();

        PlatformPartnerClient.PartnerRequest partnerRequest = PlatformPartnerClient.PartnerRequest.builder()
                .birthDate(birthDate)
                .accountNumber(businessAuth.getAccountNumber())
                .accountHolderName(accountHolderName)
                .partnerName(partnerName)
                .bankCode(businessAuth.getBankCode())
                .build();

        try {
            if (isNewRegistration) {
                platformPartnerClientService.registerPartnerIfAbsent(member, partnerRequest);
            } else {
                platformPartnerClientService.updatePartner(member, partnerRequest);
            }
        } catch (RuntimeException e) {
            businessAuthWriteService.markFailed(businessAuthId);
            throw e; // 그대로 전파 — outboxEventQueue의 재시도(2회)→DLX로 이어진다.
        }

        businessAuthWriteService.markRegistrationSuccess(businessAuthId, memberId);
    }

    private Member requireCurrentCreator() {
        Member member = memberService.securityMemberRead();
        if (member == null) {
            throw new UnauthorizedException("로그인이 필요합니다.");
        }
        member = memberPort.findById(member.getId())
                .orElseThrow(() -> new ResourceNotFoundException("존재하지 않는 회원"));
        if (member.getMemberType() != MemberType.CREATOR) {
            throw new AccessForbiddenException("계좌 인증은 creator만 등록/수정할 수 있습니다.");
        }
        return member;
    }

    /** mTxid는 20byte 제한 — UUID(하이픈 포함 36자)를 그대로 쓸 수 없어 하이픈을 뺀 32자 중 앞 20자만 쓴다. */
    private static String generateMTxid() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    }

    /**
     * partnerName은 최대 50바이트(UTF-8). Bean Validation의 {@code @Size}는 문자 수
     * 기준이라 한글(1자=3바이트) 제한을 그대로 표현할 수 없어 여기서 바이트 길이를 직접 검증한다.
     */
    /**
     * KG이니시스 정보등록 필드 규칙({@link PartnerFieldRules}) — 계좌인증을 시작하기 전에 검사해, 인증을 다 끝낸 뒤 정보등록
     * 단계(outbox 소비)에서야 실패하는 일을 막는다.
     */
    private static void validatePartnerFields(Member member, BusinessAuthRequest request) {
        PartnerFieldRules.validate(
                member.verifiedName(),
                request.accountNumber(),
                PartnerFieldRules.normalizePhoneNumber(member.getPhoneNumber()),
                member.getEmail(),
                member.verifiedBirthDateYyyyMmDd());
    }

    private void validatePartnerName(String partnerName) {
        int byteLength = partnerName.getBytes(StandardCharsets.UTF_8).length;
        if (byteLength > MAX_PARTNER_NAME_BYTES) {
            throw new IllegalArgumentException(
                    "정산 파트너(상호)명은 " + MAX_PARTNER_NAME_BYTES + "바이트를 초과할 수 없습니다: " + partnerName);
        }
    }
}
