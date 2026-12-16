package com.yeogong.demo.member.service;

import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.member.business.port.BusinessAuthPort;
import com.yeogong.demo.event.event.BusinessAuthPartnerContactSyncEvent;
import com.yeogong.demo.event.event.MemberUpdateEvent;
import com.yeogong.demo.exception.NonMemberException;
import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.entity.BusinessAuth;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.dto.AuthCheckResponse;
import com.yeogong.demo.member.dto.IdentityVerificationResponse;
import com.yeogong.demo.member.dto.VerifiedCustomer;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.util.CiHashUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import com.yeogong.demo.member.port.IdentityVerificationClient;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class IdentityVerificationServiceTest {

    @Mock private MemberPort memberPort;
    @Mock private BusinessAuthPort businessAuthPort;
    @Mock private RedisUserInfoService    redisUserInfoService;
    @Mock private OutboxEventPublisher    outboxEventPublisher;
    @Mock private IdentityVerificationClient identityVerificationClient;
    @Mock private CiHashUtil              ciHashUtil;
    @Mock private MemberCacheRefresher    memberCacheRefresher;

    @InjectMocks private IdentityVerificationService identityVerificationService;

    private static final Long MEMBER_ID = 1L;

    @BeforeEach
    void injectSelf() {
        // @Lazy @Autowired self-injection 필드는 단위 테스트에선 프록시가 없으므로 자기 자신으로 채운다 —
        // applyVerifiedIdentity의 실제 동작(벌크 UPDATE·outbox 적재)까지 함께 검증한다.
        ReflectionTestUtils.setField(identityVerificationService, "self", identityVerificationService);
    }

    // ════════════════════════════════════════════════════════════════════
    //  verifyIdentity — 본인인증 확인
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("verifyIdentity — 본인인증 확인")
    class VerifyIdentityTests {

        private static final String STORED_UUID = "aaaabbbb-cccc-dddd-eeee-ffffffffffff";

        @Test
        @DisplayName("identityVerificationId가 없으면 RuntimeException을 던지고 Redis 조회 없음")
        void verifyIdentity_missingId_throwsRuntimeException() {
            Member member = memberWithId();

            assertThatThrownBy(() -> identityVerificationService.verifyIdentity(member, null))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("identityVerificationId가 필요합니다");

            verify(redisUserInfoService, never()).getAndDeleteIdentityVerification(any());
        }

        @Test
        @DisplayName("Redis에 저장된 값이 없으면 RuntimeException을 던지고 PortOne 호출 없음")
        void verifyIdentity_noRedisValue_throwsRuntimeException() {
            Member member = memberWithId();
            when(redisUserInfoService.getAndDeleteIdentityVerification(MEMBER_ID)).thenReturn(null);

            assertThatThrownBy(() -> identityVerificationService.verifyIdentity(member, STORED_UUID))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("인증 정보가 없거나 일치하지 않습니다");

            verify(identityVerificationClient, never()).fetch(anyString());
        }

        @Test
        @DisplayName("Redis 저장 uuid와 요청 uuid 불일치 → RuntimeException을 던지고 PortOne 호출 없음")
        void verifyIdentity_redisMismatch_throwsRuntimeException() {
            Member member = memberWithId();
            when(redisUserInfoService.getAndDeleteIdentityVerification(MEMBER_ID)).thenReturn("other-uuid");

            assertThatThrownBy(() -> identityVerificationService.verifyIdentity(member, STORED_UUID))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("인증 정보가 없거나 일치하지 않습니다");

            verify(identityVerificationClient, never()).fetch(anyString());
        }

        @Test
        @DisplayName("PortOne API가 null을 반환하면 RuntimeException을 던지고 DB 쓰기 없음")
        void verifyIdentity_portOneReturnsNull_throwsRuntimeException() {
            Member member = memberWithId();
            stubRedisAndPortOne(null);

            assertThatThrownBy(() -> identityVerificationService.verifyIdentity(member, STORED_UUID))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("인증되지않았습니다");

            verify(memberPort, never()).updateVerificationInfo(any());
        }

        @Test
        @DisplayName("PortOne status가 VERIFIED가 아니면 RuntimeException을 던진다")
        void verifyIdentity_portOneNotVerified_throwsRuntimeException() {
            Member member = memberWithId();
            stubRedisAndPortOne(new IdentityVerificationResponse("READY", null));

            assertThatThrownBy(() -> identityVerificationService.verifyIdentity(member, STORED_UUID))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("인증되지않았습니다");
        }

        @Test
        @DisplayName("본인인증 조회 포트에 요청받은 identityVerificationId를 그대로 넘긴다")
        void verifyIdentity_callsPortOneWithCorrectUrl() {
            Member member = memberWithId();
            when(redisUserInfoService.getAndDeleteIdentityVerification(MEMBER_ID)).thenReturn(STORED_UUID);
            ArgumentCaptor<String> idCaptor = ArgumentCaptor.forClass(String.class);
            when(identityVerificationClient.fetch(idCaptor.capture()))
                    .thenReturn(new IdentityVerificationResponse("VERIFIED", buildVerifiedCustomer("MALE")));

            identityVerificationService.verifyIdentity(member, STORED_UUID);

            assertThat(idCaptor.getValue()).isEqualTo(STORED_UUID);
        }

        @Test
        @DisplayName("모든 검증 통과(VERIFIED) → 회원을 DB에서 재조회하지 않고, 넘겨받은 회원에 도메인 갱신 후 벌크 UPDATE·캐시 즉시 갱신")
        void verifyIdentity_allChecksPass_updatesWithoutRefetch() {
            Member member = memberWithId();
            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", buildVerifiedCustomer("MALE")));

            assertThatCode(() -> identityVerificationService.verifyIdentity(member, STORED_UUID))
                    .doesNotThrowAnyException();

            verify(memberPort, never()).findById(anyLong());
            verify(member).updateVerificationInfo(eq("010-1234-5678"), eq("테스트이름"), eq(1990), eq(5), eq(10), eq(Gender.MALE), eq(null));
            verify(memberPort).updateVerificationInfo(member);
            // 본인인증 경로는 outbox 대신 커밋 직후 캐시를 직접 갱신한다(applyVerifiedIdentity 참고)
            verify(memberCacheRefresher).refreshAfterCommit(MEMBER_ID);
            verify(outboxEventPublisher, never()).publish(eq(OutboxEventType.MEMBER_UPDATE), any());
        }

        @Test
        @DisplayName("PortOne 응답에 verifiedCustomer가 없으면 DB 쓰기·이벤트 발행 없이 끝난다")
        void verifyIdentity_nullVerifiedCustomer_doesNothing() {
            Member member = memberWithId();
            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", null));

            identityVerificationService.verifyIdentity(member, STORED_UUID);

            verify(memberPort, never()).updateVerificationInfo(any());
            verifyNoInteractions(outboxEventPublisher);
        }

        @Test
        @DisplayName("verifiedCustomer의 gender가 null이면 Gender.NONE으로 저장된다")
        void verifyIdentity_nullGender_setsGenderNone() {
            Member member = memberWithId();
            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", buildVerifiedCustomer(null)));

            identityVerificationService.verifyIdentity(member, STORED_UUID);

            verify(member).updateVerificationInfo(anyString(), any(), any(), any(), any(), eq(Gender.NONE), eq(null));
        }

        @Test
        @DisplayName("birthDate가 YYYY-MM-DD 형식이면 year/month/day로 분리되어 저장된다")
        void verifyIdentity_birthDateParsed_splitIntoYearMonthDay() {
            Member member = memberWithId();
            VerifiedCustomer vc = new VerifiedCustomer(null, null, "홍길동", "FEMALE", "2000-12-31", null, "010-9999-8888", false);
            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", vc));

            identityVerificationService.verifyIdentity(member, STORED_UUID);

            verify(member).updateVerificationInfo(eq("010-9999-8888"), eq("홍길동"), eq(2000), eq(12), eq(31), eq(Gender.FEMALE), eq(null));
        }

        // ── 본인인증 재시도(실명 변경) 관련 테스트 ──────────────────────────

        @Test
        @DisplayName("재인증으로 실명이 바뀌면 도메인의 resetBusinessAuthCompleted를 호출한다")
        void verifyIdentity_reVerification_nameChanged_callsResetBusinessAuthCompleted() {
            Member member = memberWithId();
            when(member.getName()).thenReturn("이전이름");
            VerifiedCustomer vc = new VerifiedCustomer(null, null, "새이름", "MALE", "1990-05-10", null, "010-1234-5678", false);
            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", vc));

            identityVerificationService.verifyIdentity(member, STORED_UUID);

            verify(member).resetBusinessAuthCompleted();
        }

        @Test
        @DisplayName("실명이 바뀌어 도메인이 businessAuthCompleted를 실제로 true→false로 뒤집으면 DB에도 반영한다")
        void verifyIdentity_reVerification_nameChanged_flagFlipped_resetsInDb() {
            Member member = memberWithId();
            when(member.getName()).thenReturn("이전이름");
            when(member.getBusinessAuthCompleted()).thenReturn(true, false);
            VerifiedCustomer vc = new VerifiedCustomer(null, null, "새이름", "MALE", "1990-05-10", null, "010-1234-5678", false);
            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", vc));

            identityVerificationService.verifyIdentity(member, STORED_UUID);

            verify(memberPort).resetBusinessAuthCompleted(MEMBER_ID);
        }

        @Test
        @DisplayName("실명이 바뀌었어도 도메인이 플래그를 바꾸지 않았으면(임시 조치 no-op) DB에 쓰지 않는다")
        void verifyIdentity_reVerification_nameChanged_flagUnchanged_doesNotResetInDb() {
            Member member = memberWithId();
            when(member.getName()).thenReturn("이전이름");
            when(member.getBusinessAuthCompleted()).thenReturn(true);
            VerifiedCustomer vc = new VerifiedCustomer(null, null, "새이름", "MALE", "1990-05-10", null, "010-1234-5678", false);
            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", vc));

            identityVerificationService.verifyIdentity(member, STORED_UUID);

            verify(memberPort, never()).resetBusinessAuthCompleted(anyLong());
        }

        @Test
        @DisplayName("재인증인데 실명이 그대로면 businessAuthCompleted를 건드리지 않는다")
        void verifyIdentity_reVerification_nameUnchanged_doesNotResetBusinessAuthCompleted() {
            Member member = memberWithId();
            when(member.getName()).thenReturn("홍길동");
            VerifiedCustomer vc = new VerifiedCustomer(null, null, "홍길동", "MALE", "1990-05-10", null, "010-1234-5678", false);
            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", vc));

            identityVerificationService.verifyIdentity(member, STORED_UUID);

            verify(member, never()).resetBusinessAuthCompleted();
            verify(memberPort, never()).resetBusinessAuthCompleted(anyLong());
        }

        @Test
        @DisplayName("최초 본인인증(기존 실명 없음)이면 businessAuthCompleted를 건드리지 않는다")
        void verifyIdentity_firstVerification_doesNotResetBusinessAuthCompleted() {
            Member member = memberWithId();
            VerifiedCustomer vc = new VerifiedCustomer(null, null, "홍길동", "MALE", "1990-05-10", null, "010-1234-5678", false);
            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", vc));

            identityVerificationService.verifyIdentity(member, STORED_UUID);

            verify(member, never()).resetBusinessAuthCompleted();
        }

        // ── 본인인증 재시도(전화번호 변경) 관련 테스트 ──────────────────────

        @Test
        @DisplayName("실명은 그대로인데 전화번호만 바뀌고 계좌 인증을 이미 등록했으면 파트너 연락처 재동기화 이벤트를 발행한다")
        void verifyIdentity_reVerification_phoneChangedOnly_publishesPartnerContactSyncEvent() {
            Member member = memberWithId();
            when(member.getName()).thenReturn("홍길동");
            when(member.getPhoneNumber()).thenReturn("010-0000-0000");
            VerifiedCustomer vc = new VerifiedCustomer(null, null, "홍길동", "MALE", "1990-05-10", null, "010-1234-5678", false);
            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", vc));
            when(businessAuthPort.findByMemberIdAndDeletedFalse(MEMBER_ID))
                    .thenReturn(Optional.of(mock(BusinessAuth.class)));

            identityVerificationService.verifyIdentity(member, STORED_UUID);

            verify(member, never()).resetBusinessAuthCompleted();
            ArgumentCaptor<BusinessAuthPartnerContactSyncEvent> captor =
                    ArgumentCaptor.forClass(BusinessAuthPartnerContactSyncEvent.class);
            verify(outboxEventPublisher).publish(eq(OutboxEventType.PLATFORM_PARTNER_CONTACT_SYNC), captor.capture());
            assertThat(captor.getValue().memberId()).isEqualTo(MEMBER_ID);
        }

        @Test
        @DisplayName("전화번호가 바뀌어도 계좌 인증을 등록한 적이 없으면 파트너 연락처 재동기화 이벤트를 발행하지 않는다")
        void verifyIdentity_reVerification_phoneChanged_noExistingBusinessAuth_doesNotPublishSyncEvent() {
            Member member = memberWithId();
            when(member.getName()).thenReturn("홍길동");
            when(member.getPhoneNumber()).thenReturn("010-0000-0000");
            VerifiedCustomer vc = new VerifiedCustomer(null, null, "홍길동", "MALE", "1990-05-10", null, "010-1234-5678", false);
            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", vc));
            when(businessAuthPort.findByMemberIdAndDeletedFalse(MEMBER_ID)).thenReturn(Optional.empty());

            identityVerificationService.verifyIdentity(member, STORED_UUID);

            verify(outboxEventPublisher, never())
                    .publish(eq(OutboxEventType.PLATFORM_PARTNER_CONTACT_SYNC), any(BusinessAuthPartnerContactSyncEvent.class));
        }

        @Test
        @DisplayName("전화번호가 그대로면 파트너 연락처 재동기화 이벤트를 발행하지 않고 계좌 인증도 조회하지 않는다")
        void verifyIdentity_reVerification_phoneUnchanged_doesNotPublishSyncEvent() {
            Member member = memberWithId();
            when(member.getName()).thenReturn("홍길동");
            when(member.getPhoneNumber()).thenReturn("010-1234-5678");
            VerifiedCustomer vc = new VerifiedCustomer(null, null, "홍길동", "MALE", "1990-05-10", null, "010-1234-5678", false);
            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", vc));

            identityVerificationService.verifyIdentity(member, STORED_UUID);

            verify(outboxEventPublisher, never())
                    .publish(eq(OutboxEventType.PLATFORM_PARTNER_CONTACT_SYNC), any(BusinessAuthPartnerContactSyncEvent.class));
            verify(businessAuthPort, never()).findByMemberIdAndDeletedFalse(any());
        }

        @Test
        @DisplayName("실명과 전화번호가 함께 바뀌면 businessAuthCompleted만 초기화하고 파트너 연락처 재동기화 이벤트는 발행하지 않는다")
        void verifyIdentity_reVerification_nameAndPhoneBothChanged_onlyResetsBusinessAuthCompleted() {
            Member member = memberWithId();
            when(member.getName()).thenReturn("이전이름");
            when(member.getPhoneNumber()).thenReturn("010-0000-0000");
            VerifiedCustomer vc = new VerifiedCustomer(null, null, "새이름", "MALE", "1990-05-10", null, "010-1234-5678", false);
            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", vc));

            identityVerificationService.verifyIdentity(member, STORED_UUID);

            verify(member).resetBusinessAuthCompleted();
            verify(businessAuthPort, never()).findByMemberIdAndDeletedFalse(any());
            verify(outboxEventPublisher, never())
                    .publish(eq(OutboxEventType.PLATFORM_PARTNER_CONTACT_SYNC), any(BusinessAuthPartnerContactSyncEvent.class));
        }

        // ── CI 해시 관련 테스트 ──────────────────────────────────────────

        @Test
        @DisplayName("CI 값이 있으면 해시값과 본인 memberId로 checkDuplicateCi를 호출한다 — 자기 자신의 기존 ciHash는 중복에서 제외")
        void verifyIdentity_withCi_callsCheckDuplicateCiWithHashAndOwnId() {
            Member member = memberWithId();
            String rawCi    = "RAW_CI_VALUE_12345";
            String hashedCi = "a".repeat(64);
            when(ciHashUtil.hash(rawCi)).thenReturn(hashedCi);
            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", buildVerifiedCustomerWithCi(rawCi)));

            identityVerificationService.verifyIdentity(member, STORED_UUID);

            verify(memberPort).checkDuplicateCi(hashedCi, MEMBER_ID);
        }

        @Test
        @DisplayName("CI 값이 null이면 checkDuplicateCi가 호출되지 않는다")
        void verifyIdentity_withNullCi_doesNotCallCheckDuplicateCi() {
            Member member = memberWithId();
            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", buildVerifiedCustomer("MALE")));

            identityVerificationService.verifyIdentity(member, STORED_UUID);

            verify(memberPort, never()).checkDuplicateCi(anyString(), any());
            verify(ciHashUtil, never()).hash(anyString());
        }

        @Test
        @DisplayName("checkDuplicateCi에서 예외 발생 시 회원 갱신·DB 쓰기·이벤트 발행이 없다")
        void verifyIdentity_duplicateCi_throwsBeforeUpdatingMember() {
            Member member = memberWithId();
            String rawCi = "DUPLICATE_CI_VALUE";
            when(ciHashUtil.hash(rawCi)).thenReturn("b".repeat(64));
            doThrow(new RuntimeException("이미 본인인증이 완료된 계정이 존재합니다."))
                    .when(memberPort).checkDuplicateCi(anyString(), any());
            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", buildVerifiedCustomerWithCi(rawCi)));

            assertThatThrownBy(() -> identityVerificationService.verifyIdentity(member, STORED_UUID))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("이미 본인인증이 완료된 계정이 존재합니다");

            verify(member, never()).updateVerificationInfo(any(), any(), any(), any(), any(), any(), any());
            verify(memberPort, never()).updateVerificationInfo(any());
            verifyNoInteractions(outboxEventPublisher);
        }

        @Test
        @DisplayName("updateVerificationInfo에 원문 CI가 아닌 해시값(ciHash)이 전달된다")
        void verifyIdentity_withCi_passesHashNotRawCiToUpdateVerificationInfo() {
            Member member = memberWithId();
            String rawCi    = "PLAINTEXT_CI_VALUE";
            String hashedCi = "c".repeat(64);
            when(ciHashUtil.hash(rawCi)).thenReturn(hashedCi);
            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", buildVerifiedCustomerWithCi(rawCi)));

            identityVerificationService.verifyIdentity(member, STORED_UUID);

            ArgumentCaptor<String> ciHashCaptor = ArgumentCaptor.forClass(String.class);
            verify(member).updateVerificationInfo(
                    anyString(), any(), any(), any(), any(), any(), ciHashCaptor.capture());
            assertThat(ciHashCaptor.getValue())
                    .isEqualTo(hashedCi)
                    .isNotEqualTo(rawCi);
        }

        private void stubRedisAndPortOne(IdentityVerificationResponse response) {
            when(redisUserInfoService.getAndDeleteIdentityVerification(MEMBER_ID)).thenReturn(STORED_UUID);
            when(identityVerificationClient.fetch(anyString()))
                    .thenReturn(response);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  findEmailByIdentity — 이메일 찾기
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("findEmailByIdentity — 이메일 찾기")
    class FindEmailByIdentityTests {

        private static final String EMAIL_FIND_UUID = "email-find-uuid-1234";

        @Test
        @DisplayName("CI를 해시한 값으로 회원을 조회하고, 원문 CI가 아닌 해시값이 DB 조회에 쓰인다")
        void findEmail_hashesCiAndLooksUpMemberByHash() {
            String rawCi = "RAW_CI_VALUE_98765";
            String hashedCi = "c".repeat(64);
            Member member = mock(Member.class);
            when(member.getEmail()).thenReturn("owner@test.com");

            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", buildVerifiedCustomerWithCi(rawCi)));
            when(ciHashUtil.hash(rawCi)).thenReturn(hashedCi);
            when(memberPort.findByCiHash(hashedCi)).thenReturn(Optional.of(member));

            AuthCheckResponse response = identityVerificationService.findEmailByIdentity(EMAIL_FIND_UUID);

            verify(ciHashUtil).hash(rawCi);
            ArgumentCaptor<String> hashCaptor = ArgumentCaptor.forClass(String.class);
            verify(memberPort).findByCiHash(hashCaptor.capture());
            assertThat(hashCaptor.getValue()).isEqualTo(hashedCi).isNotEqualTo(rawCi);
            assertThat(response.email()).isEqualTo("owner@test.com");
        }

        @Test
        @DisplayName("해시값과 일치하는 회원이 없으면 NonMemberException을 던진다")
        void findEmail_noMatchingMember_throwsNonMemberException() {
            String rawCi = "RAW_CI_NO_MATCH";
            String hashedCi = "d".repeat(64);

            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", buildVerifiedCustomerWithCi(rawCi)));
            when(ciHashUtil.hash(rawCi)).thenReturn(hashedCi);
            when(memberPort.findByCiHash(hashedCi)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> identityVerificationService.findEmailByIdentity(EMAIL_FIND_UUID))
                    .isInstanceOf(NonMemberException.class)
                    .hasMessageContaining("일치하는 회원 정보를 찾을 수 없습니다");
        }

        @Test
        @DisplayName("identityVerificationId가 없으면 RuntimeException을 던지고 Redis/PortOne을 호출하지 않는다")
        void findEmail_missingIdentityVerificationId_throwsRuntimeException() {
            assertThatThrownBy(() -> identityVerificationService.findEmailByIdentity(null))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("identityVerificationId가 필요합니다");

            verify(redisUserInfoService, never()).getAndDeleteEmailFindVerification(any());
            verify(identityVerificationClient, never()).fetch(anyString());
        }

        @Test
        @DisplayName("Redis에 저장된 값이 없거나 만료됐으면 RuntimeException을 던지고 PortOne을 호출하지 않는다")
        void findEmail_noRedisValue_throwsRuntimeException() {
            when(redisUserInfoService.getAndDeleteEmailFindVerification(EMAIL_FIND_UUID)).thenReturn(false);

            assertThatThrownBy(() -> identityVerificationService.findEmailByIdentity(EMAIL_FIND_UUID))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("인증 정보가 없거나 만료되었습니다");

            verify(identityVerificationClient, never()).fetch(anyString());
        }

        @Test
        @DisplayName("PortOne status가 VERIFIED가 아니면 RuntimeException을 던지고 CI 조회를 하지 않는다")
        void findEmail_portOneNotVerified_throwsRuntimeException() {
            stubRedisAndPortOne(new IdentityVerificationResponse("READY", null));

            assertThatThrownBy(() -> identityVerificationService.findEmailByIdentity(EMAIL_FIND_UUID))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("인증되지않았습니다");

            verify(ciHashUtil, never()).hash(anyString());
            verify(memberPort, never()).findByCiHash(anyString());
        }

        @Test
        @DisplayName("verifiedCustomer에 CI가 없으면 RuntimeException을 던지고 DB를 조회하지 않는다")
        void findEmail_ciMissing_throwsRuntimeException() {
            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", buildVerifiedCustomer("MALE")));

            assertThatThrownBy(() -> identityVerificationService.findEmailByIdentity(EMAIL_FIND_UUID))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("CI를 확인할 수 없습니다");

            verify(ciHashUtil, never()).hash(anyString());
            verify(memberPort, never()).findByCiHash(anyString());
        }

        @Test
        @DisplayName("이메일 찾기는 회원 정보를 갱신하지 않는다 (조회만 한다)")
        void findEmail_doesNotUpdateMemberVerificationInfo() {
            String rawCi = "RAW_CI_READ_ONLY";
            String hashedCi = "e".repeat(64);
            Member member = mock(Member.class);
            when(member.getEmail()).thenReturn("readonly@test.com");

            stubRedisAndPortOne(new IdentityVerificationResponse("VERIFIED", buildVerifiedCustomerWithCi(rawCi)));
            when(ciHashUtil.hash(rawCi)).thenReturn(hashedCi);
            when(memberPort.findByCiHash(hashedCi)).thenReturn(Optional.of(member));

            identityVerificationService.findEmailByIdentity(EMAIL_FIND_UUID);

            verify(memberPort, never()).updateVerificationInfo(any());
            verify(memberPort, never()).checkDuplicateCi(anyString(), any());
            verifyNoInteractions(outboxEventPublisher);
        }

        private void stubRedisAndPortOne(IdentityVerificationResponse response) {
            when(redisUserInfoService.getAndDeleteEmailFindVerification(EMAIL_FIND_UUID)).thenReturn(true);
            when(identityVerificationClient.fetch(anyString()))
                    .thenReturn(response);
        }
    }

    // ──────────────── 헬퍼 ────────────────

    private Member memberWithId() {
        Member member = mock(Member.class);
        lenient().when(member.getId()).thenReturn(MEMBER_ID);
        return member;
    }

    private VerifiedCustomer buildVerifiedCustomer(String gender) {
        return new VerifiedCustomer(null, null, "테스트이름", gender, "1990-05-10", null, "010-1234-5678", false);
    }

    private VerifiedCustomer buildVerifiedCustomerWithCi(String ci) {
        return new VerifiedCustomer(ci, null, "테스트이름", "MALE", "1990-05-10", null, "010-1234-5678", false);
    }
}
