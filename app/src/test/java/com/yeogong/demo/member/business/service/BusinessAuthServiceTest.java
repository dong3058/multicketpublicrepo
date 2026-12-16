package com.yeogong.demo.member.business.service;

import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.member.business.port.BusinessAuthPort;
import com.yeogong.demo.member.service.MemberCacheRefresher;
import com.yeogong.demo.event.event.PlatformPartnerRegistrationEvent;
import com.yeogong.demo.event.event.MemberUpdateEvent;
import com.yeogong.demo.member.business.dto.BusinessAuthRequest;
import com.yeogong.demo.member.business.dto.BusinessAuthSubmitResult;
import com.yeogong.demo.member.business.dto.PendingAccountVerification;
import com.yeogong.demo.member.business.service.BusinessAuthService.CompletionResult;
import com.yeogong.demo.member.domain.BusinessAuthRegistrationStatus;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.BusinessAuth;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.payment.BankCode;
import com.yeogong.demo.payment.service.IniAcctChkClient;
import com.yeogong.demo.member.business.port.AccountHolderCheckClient.Step4Result;
import com.yeogong.demo.payment.service.PlatformPartnerClientService;
import com.yeogong.demo.redis.service.AccountVerificationRedisService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 이 백엔드는 KG이니시스 계좌인증(acctchk)의 STEP3(결과조회 요청)/STEP4(결과조회 응답)만 담당한다 —
 * STEP1(계좌인증 요청 팝업)/STEP2(팝업 인증 진행·결과 수신)는 프론트엔드/앱이 자체적으로 처리하므로
 * 이 테스트에서 그 부분은 검증 대상이 아니다({@code IniAcctChkClient}에 STEP1 파라미터 생성 메서드
 * 자체가 없다).
 *
 * <p>{@code processRegistration}/{@code processUpdate}는 {@code confirmVerification}이 적재한 파트너
 * 등록/수정 outbox 이벤트의 소비 로직이다. DB 쓰기 구간({@link BusinessAuthWriteService})은 mock 대신 같은
 * 리포지토리 mock을 쓰는 실제 인스턴스로 주입해, 저장·상태 전이 결과까지 함께 검증한다.</p>
 */
@ExtendWith(MockitoExtension.class)
class BusinessAuthServiceTest {

    @Mock private MemberService                  memberService;
    @Mock private MemberPort memberPort;
    @Mock private BusinessAuthPort businessAuthPort;
    @Mock private PlatformPartnerClientService    platformPartnerClientService;
    @Mock private IniAcctChkClient                iniAcctChkClient;
    @Mock private AccountVerificationRedisService accountVerificationRedisService;
    @Mock private OutboxEventPublisher            outboxEventPublisher;
    @Mock private MemberCacheRefresher memberCacheRefresher;

    private BusinessAuthWriteService businessAuthWriteService;
    private BusinessAuthService businessAuthService;

    private static final Long MEMBER_ID = 1L;
    private static final Long BUSINESS_AUTH_ID = 10L;
    private static final String MTXID = "0123456789abcdef0123";
    private static final String AUTH_REQ_URL = "https://acctchk.inicis.com/result";
    private static final String TXID = "txid123";

    @BeforeEach
    void setUp() {
        businessAuthWriteService = new BusinessAuthWriteService(
                businessAuthPort, memberPort, outboxEventPublisher, memberCacheRefresher);
        businessAuthService = new BusinessAuthService(memberService, memberPort,
                businessAuthPort, platformPartnerClientService, iniAcctChkClient,
                accountVerificationRedisService, memberCacheRefresher, businessAuthWriteService);
    }

    @Nested
    @DisplayName("initiateSubmit — 계좌 인증 신규 제출(mTxid 발급)")
    class InitiateSubmitTests {

        @Test
        @DisplayName("creator가 아니면 예외 — Redis 세션 저장 없음")
        void initiateSubmit_notBusinessCreator_throws() {
            Member audience = buildMember(MemberType.AUDIENCE, EmailWhiteList.NONE, "홍길동", 1990, 5, 10);
            when(memberService.securityMemberRead()).thenReturn(audience);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(audience));

            assertThatThrownBy(() -> businessAuthService.initiateSubmit(buildRequest()))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("creator만");

            verify(accountVerificationRedisService, never()).save(any(), any());
            verify(businessAuthPort, never()).save(any());
        }

        @Test
        @DisplayName("본인인증 자체가 안 되어 있으면(실명 미확보) 예외 — Redis 세션 저장 전에 막힌다")
        void initiateSubmit_noIdentityVerification_throwsBeforeSaving() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, null, null, null, null);
            when(memberService.securityMemberRead()).thenReturn(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            when(businessAuthPort.existsByMemberId(MEMBER_ID)).thenReturn(false);

            assertThatThrownBy(() -> businessAuthService.initiateSubmit(buildRequest()))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("본인인증을 먼저 완료");

            verify(accountVerificationRedisService, never()).save(any(), any());
        }

        @Test
        @DisplayName("본인인증이 안 되어 생년월일이 없으면 예외")
        void initiateSubmit_noBirthDate_throws() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", null, null, null);
            when(memberService.securityMemberRead()).thenReturn(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            when(businessAuthPort.existsByMemberId(MEMBER_ID)).thenReturn(false);

            assertThatThrownBy(() -> businessAuthService.initiateSubmit(buildRequest()))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("본인인증을 먼저 완료");

            verify(accountVerificationRedisService, never()).save(any(), any());
        }

        @Test
        @DisplayName("partnerName이 50바이트를 초과하면 예외 — Redis 세션 저장 전에 막힌다")
        void initiateSubmit_partnerNameTooLong_throws() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            when(memberService.securityMemberRead()).thenReturn(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));

            // 한글 1자 = UTF-8 3바이트 → 17자(51바이트)면 50바이트를 초과한다.
            String tooLong = "가".repeat(17);

            assertThatThrownBy(() -> businessAuthService.initiateSubmit(buildRequest(tooLong)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("50바이트");

            verify(businessAuthPort, never()).existsByMemberId(any());
            verify(accountVerificationRedisService, never()).save(any(), any());
        }

        @Test
        @DisplayName("정상 제출 → 즉시 저장/등록하지 않고 Redis 대기 세션만 저장한 뒤 mTxid를 반환한다")
        void initiateSubmit_valid_savesPendingSessionAndReturnsMTxid() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            when(memberService.securityMemberRead()).thenReturn(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            when(businessAuthPort.existsByMemberId(MEMBER_ID)).thenReturn(false);

            BusinessAuthSubmitResult result = businessAuthService.initiateSubmit(buildRequest());

            assertThat(result.verificationRequired()).isTrue();
            assertThat(result.mTxid()).isNotBlank();
            assertThat(result.summary()).isNull();
            verify(businessAuthPort, never()).save(any());
            verify(platformPartnerClientService, never()).registerPartnerIfAbsent(any(), any());
            verify(iniAcctChkClient, never()).queryResult(any(), any());
            verify(accountVerificationRedisService).save(eq(result.mTxid()), argThat((PendingAccountVerification p) ->
                    p.memberId().equals(MEMBER_ID)
                            && p.accountNumber().equals("110123456789")
                            && p.bankCode() == BankCode.KOOKMIN
                            && p.partnerName().equals("여공 컴퍼니")
                            && p.accountHolderName().equals("홍길동")
                            && p.birthDate().equals("19950803")
                            && !p.isUpdate()));
        }

        @Test
        @DisplayName("이미 계좌 인증을 등록한 회원이 다시 제출(POST)하면 예외 — update(PATCH)로 위임되지 않는다")
        void initiateSubmit_alreadyRegistered_throwsInsteadOfDelegating() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            when(memberService.securityMemberRead()).thenReturn(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            when(businessAuthPort.existsByMemberId(MEMBER_ID)).thenReturn(true);

            assertThatThrownBy(() -> businessAuthService.initiateSubmit(buildRequest()))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("이미 등록된 계좌 인증");

            verify(businessAuthPort, never()).findByMemberIdAndDeletedFalse(any());
            verify(accountVerificationRedisService, never()).save(any(), any());
            verify(platformPartnerClientService, never()).updatePartner(any(), any());
            verify(platformPartnerClientService, never()).registerPartnerIfAbsent(any(), any());
        }
    }

    @Nested
    @DisplayName("initiateUpdate — 계좌 인증 수정")
    class InitiateUpdateTests {

        @Test
        @DisplayName("본인인증 자체가 안 되어 있으면(실명 미확보) 예외")
        void initiateUpdate_noIdentityVerification_throwsBeforeLookup() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, null, null, null, null);
            when(memberService.securityMemberRead()).thenReturn(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));

            assertThatThrownBy(() -> businessAuthService.initiateUpdate(buildRequest()))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("본인인증을 먼저 완료");

            verify(businessAuthPort, never()).findByMemberIdAndDeletedFalse(any());
        }

        @Test
        @DisplayName("등록된 계좌 인증이 없으면 예외")
        void initiateUpdate_noExistingAuth_throws() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1990, 5, 10);
            when(memberService.securityMemberRead()).thenReturn(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            when(businessAuthPort.findByMemberIdAndDeletedFalse(MEMBER_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> businessAuthService.initiateUpdate(buildRequest()))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("등록된 계좌 인증이 없어");
        }

        @Test
        @DisplayName("계좌번호·은행코드가 모두 동일하면 재인증 없이 즉시 반영한다")
        void initiateUpdate_accountInfoUnchanged_completesWithoutVerification() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1990, 5, 10);
            when(memberService.securityMemberRead()).thenReturn(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            BusinessAuth existing = BusinessAuth.builder()
                    .memberId(MEMBER_ID)
                    .accountNumber("110123456789")
                    .bankCode(BankCode.KOOKMIN)
                    .build();
            when(businessAuthPort.findByMemberIdAndDeletedFalse(MEMBER_ID)).thenReturn(Optional.of(existing));

            BusinessAuthSubmitResult result = businessAuthService.initiateUpdate(buildRequest());

            assertThat(result.verificationRequired()).isFalse();
            assertThat(result.summary()).isNotNull();
            assertThat(result.summary().getAccountHolderName()).isEqualTo("홍길동");
            verify(accountVerificationRedisService, never()).save(any(), any());
            verify(platformPartnerClientService, never()).updatePartner(any(), any());
            verify(memberCacheRefresher).refreshAfterCommit(any());
            // PortOne 재검증은 생략되지만, 우리 DB의 partnerName은 이 자리에서 즉시 최신 입력값으로
            // 갱신된다(task.md 6-5).
            assertThat(existing.getPartnerName()).isEqualTo("여공 컴퍼니");
        }

        @Test
        @DisplayName("partnerName이 50바이트를 초과하면 예외 — 기존 계좌 인증 조회 전에 막힌다")
        void initiateUpdate_partnerNameTooLong_throws() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1990, 5, 10);
            when(memberService.securityMemberRead()).thenReturn(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));

            String tooLong = "가".repeat(17);

            assertThatThrownBy(() -> businessAuthService.initiateUpdate(buildRequest(tooLong)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("50바이트");

            verify(businessAuthPort, never()).findByMemberIdAndDeletedFalse(any());
        }

        @Test
        @DisplayName("계좌 정보가 바뀌면 즉시 반영하지 않고 Redis 대기 세션을 저장한 뒤 mTxid를 반환한다")
        void initiateUpdate_accountInfoChanged_requiresVerification() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            when(memberService.securityMemberRead()).thenReturn(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            BusinessAuth existing = BusinessAuth.builder()
                    .memberId(MEMBER_ID)
                    .accountNumber("999999999999")
                    .bankCode(BankCode.SHINHAN)
                    .build();
            existing.markSuccess(); // 이전에 이미 SUCCESS로 등록 완료됐던 상태를 재현
            ReflectionTestUtils.setField(existing, "id", BUSINESS_AUTH_ID);
            when(businessAuthPort.findByMemberIdAndDeletedFalse(MEMBER_ID)).thenReturn(Optional.of(existing));

            BusinessAuthSubmitResult result = businessAuthService.initiateUpdate(buildRequest());

            assertThat(result.verificationRequired()).isTrue();
            assertThat(result.mTxid()).isNotBlank();
            verify(accountVerificationRedisService).save(eq(result.mTxid()), argThat((PendingAccountVerification p) ->
                    p.isUpdate() && p.accountNumber().equals("110123456789") && p.birthDate().equals("19950803")));
            verify(platformPartnerClientService, never()).updatePartner(any(), any());
            assertThat(existing.getAccountNumber()).isEqualTo("999999999999"); // 아직 반영 안 됨(확인 전)
        }

        @Test
        @DisplayName("실명이 바뀐 케이스(businessAuthCompleted=false)면 계좌·은행코드가 동일해도 재인증을 강제한다")
        void initiateUpdate_nameChangedSinceLastAuth_forcesVerificationEvenIfAccountInfoUnchanged() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1990, 5, 10);
            ReflectionTestUtils.setField(creator, "businessAuthCompleted", false);
            when(memberService.securityMemberRead()).thenReturn(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            BusinessAuth existing = BusinessAuth.builder()
                    .memberId(MEMBER_ID)
                    .accountNumber("110123456789")
                    .bankCode(BankCode.KOOKMIN)
                    .build();
            existing.markSuccess();
            when(businessAuthPort.findByMemberIdAndDeletedFalse(MEMBER_ID)).thenReturn(Optional.of(existing));

            BusinessAuthSubmitResult result = businessAuthService.initiateUpdate(buildRequest());

            assertThat(result.verificationRequired()).isTrue();
            verify(accountVerificationRedisService).save(any(), any());
        }
    }

    @Nested
    @DisplayName("confirmVerification — 이니시스 STEP3/4 결과조회 확인")
    class ConfirmVerificationTests {

        @Test
        @DisplayName("Redis 대기 세션이 없으면(만료/중복 요청) EXPIRED_OR_DUPLICATE — STEP3 호출 없음")
        void confirmVerification_sessionMissing_returnsExpiredOrDuplicate() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            when(memberService.securityMemberRead()).thenReturn(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            when(accountVerificationRedisService.getAndDelete(MTXID)).thenReturn(Optional.empty());

            CompletionResult result = businessAuthService.confirmVerification(MTXID, AUTH_REQ_URL, TXID);

            assertThat(result).isEqualTo(CompletionResult.EXPIRED_OR_DUPLICATE);
            verify(iniAcctChkClient, never()).queryResult(any(), any());
        }

        @Test
        @DisplayName("대기 세션의 memberId가 현재 로그인한 회원과 다르면 STEP3 호출 없이 FAILED")
        void confirmVerification_memberMismatch_returnsFailedWithoutStep3() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            when(memberService.securityMemberRead()).thenReturn(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            PendingAccountVerification pendingOfOtherMember = new PendingAccountVerification(
                    999L, "110123456789", BankCode.KOOKMIN, "여공 컴퍼니", "홍길동", "19950803", false);
            when(accountVerificationRedisService.getAndDelete(MTXID)).thenReturn(Optional.of(pendingOfOtherMember));

            CompletionResult result = businessAuthService.confirmVerification(MTXID, AUTH_REQ_URL, TXID);

            assertThat(result).isEqualTo(CompletionResult.FAILED);
            verify(iniAcctChkClient, never()).queryResult(any(), any());
            verify(businessAuthPort, never()).save(any());
        }

        @Test
        @DisplayName("STEP3/4 결과조회가 실패(resultCode != 0000)면 FAILED — 저장/등록 없음")
        void confirmVerification_step4Fails_returnsFailedWithoutSaving() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            when(memberService.securityMemberRead()).thenReturn(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            PendingAccountVerification pending = buildPending(false);
            when(accountVerificationRedisService.getAndDelete(MTXID)).thenReturn(Optional.of(pending));
            Step4Result step4Result = new Step4Result("0002", "실패", TXID);
            when(iniAcctChkClient.queryResult(AUTH_REQ_URL, TXID)).thenReturn(step4Result);
            when(iniAcctChkClient.isSuccess(step4Result)).thenReturn(false);

            CompletionResult result = businessAuthService.confirmVerification(MTXID, AUTH_REQ_URL, TXID);

            assertThat(result).isEqualTo(CompletionResult.FAILED);
            verify(businessAuthPort, never()).save(any());
            verify(platformPartnerClientService, never()).registerPartnerIfAbsent(any(), any());
        }

        @Test
        @DisplayName("신규 제출 검증 성공 → BusinessAuth 저장 + PLATFORM_PARTNER_REGISTER outbox 적재, 이니시스 직접 호출 없음")
        void confirmVerification_successNewSubmit_savesAndPublishesRegisterEvent() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            when(memberService.securityMemberRead()).thenReturn(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            PendingAccountVerification pending = buildPending(false);
            when(accountVerificationRedisService.getAndDelete(MTXID)).thenReturn(Optional.of(pending));
            Step4Result step4Result = new Step4Result("0000", "성공", TXID);
            when(iniAcctChkClient.queryResult(AUTH_REQ_URL, TXID)).thenReturn(step4Result);
            when(iniAcctChkClient.isSuccess(step4Result)).thenReturn(true);
            when(businessAuthPort.save(any())).thenAnswer(invocation -> {
                BusinessAuth saved = invocation.getArgument(0);
                ReflectionTestUtils.setField(saved, "id", 77L);
                return saved;
            });

            CompletionResult result = businessAuthService.confirmVerification(MTXID, AUTH_REQ_URL, TXID);

            assertThat(result).isEqualTo(CompletionResult.SUCCESS);
            verify(businessAuthPort).save(argThat((BusinessAuth ba) ->
                    ba.getMemberId().equals(MEMBER_ID)
                            && ba.getAccountNumber().equals("110123456789") && ba.getBankCode() == BankCode.KOOKMIN));
            verify(outboxEventPublisher).publish(eq(OutboxEventType.PLATFORM_PARTNER_REGISTER),
                    eq(new PlatformPartnerRegistrationEvent(77L, MEMBER_ID, "여공 컴퍼니")));
            verifyNoInteractions(platformPartnerClientService);
        }

        @Test
        @DisplayName("수정 검증 성공 → 기존 BusinessAuth 갱신·PENDING 전환 + PLATFORM_PARTNER_UPDATE outbox 적재, 이니시스 직접 호출 없음")
        void confirmVerification_successUpdate_updatesExistingAndPublishesUpdateEvent() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            when(memberService.securityMemberRead()).thenReturn(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            PendingAccountVerification pending = buildPending(true);
            when(accountVerificationRedisService.getAndDelete(MTXID)).thenReturn(Optional.of(pending));
            Step4Result step4Result = new Step4Result("0000", "성공", TXID);
            when(iniAcctChkClient.queryResult(AUTH_REQ_URL, TXID)).thenReturn(step4Result);
            when(iniAcctChkClient.isSuccess(step4Result)).thenReturn(true);
            BusinessAuth existing = BusinessAuth.builder()
                    .memberId(MEMBER_ID)
                    .accountNumber("999999999999")
                    .bankCode(BankCode.SHINHAN)
                    .build();
            ReflectionTestUtils.setField(existing, "id", 88L);
            existing.markSuccess();
            when(businessAuthPort.findByMemberIdAndDeletedFalse(MEMBER_ID)).thenReturn(Optional.of(existing));

            CompletionResult result = businessAuthService.confirmVerification(MTXID, AUTH_REQ_URL, TXID);

            assertThat(result).isEqualTo(CompletionResult.SUCCESS);
            verify(businessAuthPort, never()).save(any());
            assertThat(existing.getAccountNumber()).isEqualTo("110123456789");
            assertThat(existing.getBankCode()).isEqualTo(BankCode.KOOKMIN);
            assertThat(existing.getPartnerName()).isEqualTo("여공 컴퍼니");
            assertThat(existing.getRegistrationStatus()).isEqualTo(BusinessAuthRegistrationStatus.PENDING);
            verify(outboxEventPublisher).publish(eq(OutboxEventType.PLATFORM_PARTNER_UPDATE),
                    eq(new PlatformPartnerRegistrationEvent(88L, MEMBER_ID, "여공 컴퍼니")));
            verifyNoInteractions(platformPartnerClientService);
        }
    }

    @Nested
    @DisplayName("resyncPartnerContactInfo — 본인인증 전화번호 변경에 따른 파트너 연락처 재동기화(task.md 2번)")
    class ResyncPartnerContactInfoTests {

        @Test
        @DisplayName("회원/계좌 인증이 모두 존재하면 기존 계좌 정보 그대로 updatePartner를 호출한다")
        void resyncPartnerContactInfo_existingMemberAndAuth_callsUpdatePartner() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            BusinessAuth existing = BusinessAuth.builder()
                    .memberId(MEMBER_ID)
                    .accountNumber("110123456789")
                    .bankCode(BankCode.KOOKMIN)
                    .build();
            when(businessAuthPort.findByMemberIdAndDeletedFalse(MEMBER_ID)).thenReturn(Optional.of(existing));

            businessAuthService.resyncPartnerContactInfo(MEMBER_ID);

            verify(platformPartnerClientService).updatePartner(eq(creator), argThat(req ->
                    req.getAccountNumber().equals("110123456789")
                            && req.getBankCode() == BankCode.KOOKMIN
                            && req.getAccountHolderName().equals("홍길동")
                            && req.getBirthDate().equals("19950803")));
        }

        @Test
        @DisplayName("회원을 찾지 못하면 updatePartner를 호출하지 않는다")
        void resyncPartnerContactInfo_memberMissing_doesNotCallUpdatePartner() {
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.empty());

            businessAuthService.resyncPartnerContactInfo(MEMBER_ID);

            verify(platformPartnerClientService, never()).updatePartner(any(), any());
            verify(businessAuthPort, never()).findByMemberIdAndDeletedFalse(any());
        }

        @Test
        @DisplayName("등록된 계좌 인증이 없으면 updatePartner를 호출하지 않는다")
        void resyncPartnerContactInfo_noExistingAuth_doesNotCallUpdatePartner() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            when(businessAuthPort.findByMemberIdAndDeletedFalse(MEMBER_ID)).thenReturn(Optional.empty());

            businessAuthService.resyncPartnerContactInfo(MEMBER_ID);

            verify(platformPartnerClientService, never()).updatePartner(any(), any());
        }
    }

    @Nested
    @DisplayName("processRegistration/processUpdate — 파트너 등록/수정 outbox 소비 로직(트랜잭션 밖 이니시스 호출 + 결과 반영)")
    class ProcessPortOneCallTests {

        @Test
        @DisplayName("BusinessAuth가 이미 삭제됐으면 이니시스 호출 없이 조용히 스킵한다")
        void processRegistration_businessAuthDeleted_skips() {
            BusinessAuth deleted = BusinessAuth.builder().memberId(MEMBER_ID).accountNumber("110123456789").bankCode(BankCode.KOOKMIN).build();
            deleted.softDelete();
            when(businessAuthPort.findById(BUSINESS_AUTH_ID)).thenReturn(Optional.of(deleted));

            assertThatCode(() -> businessAuthService.processRegistration(BUSINESS_AUTH_ID, MEMBER_ID, "여공 컴퍼니"))
                    .doesNotThrowAnyException();

            verify(platformPartnerClientService, never()).registerPartnerIfAbsent(any(), any());
            verify(memberPort, never()).findById(any());
        }

        @Test
        @DisplayName("BusinessAuth 자체가 존재하지 않으면 스킵한다")
        void processRegistration_businessAuthNotFound_skips() {
            when(businessAuthPort.findById(BUSINESS_AUTH_ID)).thenReturn(Optional.empty());

            assertThatCode(() -> businessAuthService.processRegistration(BUSINESS_AUTH_ID, MEMBER_ID, "여공 컴퍼니"))
                    .doesNotThrowAnyException();

            verify(platformPartnerClientService, never()).registerPartnerIfAbsent(any(), any());
        }

        @Test
        @DisplayName("회원이 이미 삭제됐으면(탈퇴) 이니시스 호출 없이 스킵한다")
        void processRegistration_memberNotFound_skips() {
            BusinessAuth businessAuth = BusinessAuth.builder().memberId(MEMBER_ID).accountNumber("110123456789").bankCode(BankCode.KOOKMIN).build();
            when(businessAuthPort.findById(BUSINESS_AUTH_ID)).thenReturn(Optional.of(businessAuth));
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.empty());

            assertThatCode(() -> businessAuthService.processRegistration(BUSINESS_AUTH_ID, MEMBER_ID, "여공 컴퍼니"))
                    .doesNotThrowAnyException();

            verify(platformPartnerClientService, never()).registerPartnerIfAbsent(any(), any());
        }

        @Test
        @DisplayName("등록 성공 시 registrationStatus=SUCCESS, completeBusinessAuth()가 세팅되고 회원 캐시가 즉시 갱신된다")
        void processRegistration_success_marksSuccessAndCompletesBusinessAuth() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            ReflectionTestUtils.setField(creator, "businessAuthCompleted", false);
            BusinessAuth businessAuth = BusinessAuth.builder().memberId(MEMBER_ID).accountNumber("110123456789").bankCode(BankCode.KOOKMIN).build();
            when(businessAuthPort.findById(BUSINESS_AUTH_ID)).thenReturn(Optional.of(businessAuth));
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));

            businessAuthService.processRegistration(BUSINESS_AUTH_ID, MEMBER_ID, "여공 컴퍼니");

            verify(platformPartnerClientService).registerPartnerIfAbsent(eq(creator), argThat(req ->
                    req.getBirthDate().equals("19950803")
                            && req.getAccountHolderName().equals("홍길동")
                            && req.getAccountNumber().equals("110123456789")
                            && req.getPartnerName().equals("여공 컴퍼니")
                            && req.getBankCode() == BankCode.KOOKMIN));
            assertThat(businessAuth.getRegistrationStatus()).isEqualTo(BusinessAuthRegistrationStatus.SUCCESS);
            assertThat(creator.getBusinessAuthCompleted()).isTrue();
            verify(memberCacheRefresher).refreshAfterCommit(any());
        }

        @Test
        @DisplayName("이니시스 등록 실패 시 BusinessAuthWriteService.markFailed로 FAIL을 남기고 예외를 그대로 전파한다")
        void processRegistration_partnerCallFails_marksFailedAndPropagates() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            // creator는 임시 조치(KG이니시스 API 임시 비활성화)로 businessAuthCompleted 기본값이 true라, "실패가
            // 완료 표시를 건드리지 않는다"를 검증하려면 먼저 false로 맞춰 둬야 한다.
            ReflectionTestUtils.setField(creator, "businessAuthCompleted", false);
            BusinessAuth businessAuth = BusinessAuth.builder().memberId(MEMBER_ID).accountNumber("110123456789").bankCode(BankCode.KOOKMIN).build();
            when(businessAuthPort.findById(BUSINESS_AUTH_ID)).thenReturn(Optional.of(businessAuth));
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            doThrow(new IllegalArgumentException("요청한 예금주명이 실제 계좌 명의와 일치하지 않습니다."))
                    .when(platformPartnerClientService).registerPartnerIfAbsent(any(), any());

            assertThatThrownBy(() -> businessAuthService.processRegistration(BUSINESS_AUTH_ID, MEMBER_ID, "여공 컴퍼니"))
                    .isInstanceOf(IllegalArgumentException.class);

            assertThat(businessAuth.getRegistrationStatus()).isEqualTo(BusinessAuthRegistrationStatus.FAIL);
            assertThat(creator.getBusinessAuthCompleted()).isFalse();
            verify(memberCacheRefresher, never()).refreshAfterCommit(any());
        }

        @Test
        @DisplayName("processUpdate는 registerPartnerIfAbsent가 아니라 updatePartner를 호출한다")
        void processUpdate_success_callsUpdatePartnerNotRegister() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            BusinessAuth businessAuth = BusinessAuth.builder().memberId(MEMBER_ID).accountNumber("110123456789").bankCode(BankCode.KOOKMIN).build();
            when(businessAuthPort.findById(BUSINESS_AUTH_ID)).thenReturn(Optional.of(businessAuth));
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));

            businessAuthService.processUpdate(BUSINESS_AUTH_ID, MEMBER_ID, "여공 컴퍼니");

            verify(platformPartnerClientService).updatePartner(eq(creator), any());
            verify(platformPartnerClientService, never()).registerPartnerIfAbsent(any(), any());
            assertThat(businessAuth.getRegistrationStatus()).isEqualTo(BusinessAuthRegistrationStatus.SUCCESS);
        }
    }

    @Nested
    @DisplayName("BusinessAuthWriteService.markFailed — 실패 마킹")
    class MarkFailedTests {

        @Test
        @DisplayName("대상 BusinessAuth를 FAIL로 마킹한다")
        void markFailed_marksBusinessAuthFail() {
            BusinessAuth businessAuth = BusinessAuth.builder().memberId(MEMBER_ID).accountNumber("110123456789").bankCode(BankCode.KOOKMIN).build();
            when(businessAuthPort.findById(BUSINESS_AUTH_ID)).thenReturn(Optional.of(businessAuth));

            businessAuthWriteService.markFailed(BUSINESS_AUTH_ID);

            assertThat(businessAuth.getRegistrationStatus()).isEqualTo(BusinessAuthRegistrationStatus.FAIL);
        }

        @Test
        @DisplayName("대상이 존재하지 않으면 예외 없이 아무 것도 하지 않는다")
        void markFailed_notFound_doesNothing() {
            when(businessAuthPort.findById(BUSINESS_AUTH_ID)).thenReturn(Optional.empty());

            assertThatCode(() -> businessAuthWriteService.markFailed(BUSINESS_AUTH_ID)).doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("getMine — 내 계좌 인증 조회")
    class GetMineTests {

        @Test
        @DisplayName("creator가 아니면 예외")
        void getMine_notCreator_throws() {
            Member audience = buildMember(MemberType.AUDIENCE, EmailWhiteList.NONE, "홍길동", 1990, 5, 10);
            when(memberService.securityMemberRead()).thenReturn(audience);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(audience));

            assertThatThrownBy(() -> businessAuthService.getMine())
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("creator만");
        }

        @Test
        @DisplayName("등록된 계좌 인증이 없으면 null을 반환한다(예외 아님)")
        void getMine_noExistingAuth_returnsNull() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            when(memberService.securityMemberRead()).thenReturn(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            when(businessAuthPort.findByMemberIdAndDeletedFalse(MEMBER_ID)).thenReturn(Optional.empty());

            assertThat(businessAuthService.getMine()).isNull();
        }

        @Test
        @DisplayName("등록된 계좌 인증이 있으면 마스킹된 요약 정보(등록 상태 포함)를 반환한다")
        void getMine_existingAuth_returnsSummary() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            when(memberService.securityMemberRead()).thenReturn(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            BusinessAuth existing = BusinessAuth.builder()
                    .memberId(MEMBER_ID)
                    .accountNumber("110123456789")
                    .bankCode(BankCode.KOOKMIN)
                    .build();
            existing.markSuccess();
            when(businessAuthPort.findByMemberIdAndDeletedFalse(MEMBER_ID)).thenReturn(Optional.of(existing));

            var summary = businessAuthService.getMine();

            assertThat(summary).isNotNull();
            assertThat(summary.getAccountHolderName()).isEqualTo("홍길동");
            assertThat(summary.getAccountNumber()).isEqualTo("110*********");
            assertThat(summary.getBankCode()).isEqualTo(BankCode.KOOKMIN);
            assertThat(summary.getRegistrationStatus()).isEqualTo(BusinessAuthRegistrationStatus.SUCCESS);
        }
    }

    @Nested
    @DisplayName("registerPartnerSkippingAccountVerificationForTest — 연동 테스트용 정보등록(계좌인증 생략)")
    class RegisterPartnerForTestTests {

        @Test
        @DisplayName("BusinessAuth가 없으면 신규로 저장하고 PLATFORM_PARTNER_REGISTER outbox를 적재한다")
        void newPartner_savesAndPublishesRegister() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            when(businessAuthPort.findByMemberIdAndDeletedFalse(MEMBER_ID)).thenReturn(Optional.empty());
            BusinessAuth saved = BusinessAuth.builder().memberId(MEMBER_ID).accountNumber("110123456789")
                    .bankCode(BankCode.KOOKMIN).partnerName("여공 컴퍼니").build();
            ReflectionTestUtils.setField(saved, "id", BUSINESS_AUTH_ID);
            when(businessAuthPort.save(any())).thenReturn(saved);

            businessAuthService.registerPartnerSkippingAccountVerificationForTest(MEMBER_ID, buildRequest());

            verify(outboxEventPublisher).publish(eq(OutboxEventType.PLATFORM_PARTNER_REGISTER),
                    argThat(event -> ((PlatformPartnerRegistrationEvent) event).businessAuthId().equals(BUSINESS_AUTH_ID)));
            verifyNoInteractions(iniAcctChkClient, accountVerificationRedisService);
        }

        @Test
        @DisplayName("BusinessAuth가 이미 있으면 수정으로 처리해 PLATFORM_PARTNER_UPDATE outbox를 적재한다")
        void existingPartner_publishesUpdate() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            BusinessAuth existing = BusinessAuth.builder().memberId(MEMBER_ID).accountNumber("999")
                    .bankCode(BankCode.KOOKMIN).partnerName("옛 상호").build();
            ReflectionTestUtils.setField(existing, "id", BUSINESS_AUTH_ID);
            when(businessAuthPort.findByMemberIdAndDeletedFalse(MEMBER_ID)).thenReturn(Optional.of(existing));

            businessAuthService.registerPartnerSkippingAccountVerificationForTest(MEMBER_ID, buildRequest());

            verify(outboxEventPublisher).publish(eq(OutboxEventType.PLATFORM_PARTNER_UPDATE), any());
            assertThat(existing.getAccountNumber()).isEqualTo("110123456789");
            assertThat(existing.getRegistrationStatus()).isEqualTo(BusinessAuthRegistrationStatus.PENDING);
        }

        @Test
        @DisplayName("creator가 아니면 거절하고 아무것도 저장하지 않는다")
        void notCreator_rejected() {
            Member audience = buildMember(MemberType.AUDIENCE, EmailWhiteList.NONE, "홍길동", 1995, 8, 3);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(audience));

            assertThatThrownBy(() -> businessAuthService.registerPartnerSkippingAccountVerificationForTest(MEMBER_ID, buildRequest()))
                    .isInstanceOf(RuntimeException.class);
            verifyNoInteractions(outboxEventPublisher);
            verify(businessAuthPort, never()).save(any());
        }

        @Test
        @DisplayName("정보등록 필드 규칙을 어기면(본인인증 실명 없음) 저장 전에 거절한다")
        void noVerifiedName_rejectedBeforeSave() {
            Member creator = buildMember(MemberType.CREATOR, EmailWhiteList.NONE, null, null, null, null);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));

            assertThatThrownBy(() -> businessAuthService.registerPartnerSkippingAccountVerificationForTest(MEMBER_ID, buildRequest()))
                    .isInstanceOf(IllegalArgumentException.class);
            verifyNoInteractions(outboxEventPublisher);
        }
    }

    private Member buildMember(MemberType memberType, EmailWhiteList emailWhiteList, String name,
                                Integer year, Integer month, Integer day) {
        Member member = Member.builder()
                .email("creator@test.com")
                .nickName("창작자")
                .loginType(LoginType.LOCAL)
                .memberType(memberType)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(emailWhiteList)
                .year(year)
                .month(month)
                .day(day)
                .build();
        ReflectionTestUtils.setField(member, "id", MEMBER_ID);
        ReflectionTestUtils.setField(member, "name", name);
        ReflectionTestUtils.setField(member, "businessAuthCompleted", true);
        ReflectionTestUtils.setField(member, "phoneNumber", "010-1234-5678");
        return member;
    }

    private BusinessAuthRequest buildRequest() {
        return buildRequest("여공 컴퍼니");
    }

    private BusinessAuthRequest buildRequest(String partnerName) {
        return new BusinessAuthRequest(BankCode.KOOKMIN, "110123456789", partnerName);
    }

    private PendingAccountVerification buildPending(boolean isUpdate) {
        return new PendingAccountVerification(
                MEMBER_ID, "110123456789", BankCode.KOOKMIN, "여공 컴퍼니", "홍길동", "19950803", isUpdate);
    }
}
