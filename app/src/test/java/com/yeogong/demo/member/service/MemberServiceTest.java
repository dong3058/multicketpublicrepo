package com.yeogong.demo.member.service;

import com.yeogong.demo.performance.port.PerformancePort;
import com.yeogong.demo.member.port.MemberPort;
import com.yeogong.demo.member.business.port.BusinessAuthPort;
import com.yeogong.demo.genre.port.GenrePort;
import com.yeogong.demo.consent.service.MemberConsentService;
import com.yeogong.demo.consent.dto.ConsentHistoryResponse;
import com.yeogong.demo.inquiry.InquiryService;
import com.yeogong.demo.inquiry.InquiryType;
import com.yeogong.demo.payment.BankCode;
import com.yeogong.demo.event.event.MemberUpdateEvent;
import com.yeogong.demo.event.event.UserDelEvent;
import com.yeogong.demo.member.domain.AuthPurpose;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberEvent;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.WithdrawalBlockReason;
import com.yeogong.demo.exception.WithdrawalNotAllowedException;
import com.yeogong.demo.member.domain.entity.BusinessAuth;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.dto.AuthCheckResponse;
import com.yeogong.demo.member.dto.AuthVerificationRequest;
import com.yeogong.demo.member.dto.AuthVerificationResponse;
import com.yeogong.demo.member.dto.MemberCreateRequest;
import com.yeogong.demo.member.dto.MemberResponse;
import com.yeogong.demo.member.dto.MemberUpdateRequest;
import com.yeogong.demo.member.dto.PasswordChangeRequest;
import com.yeogong.demo.member.dto.WithdrawalEligibilityResponse;
import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.genre.GenreUpdateRequest;
import com.yeogong.demo.mail.service.MailService;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.outbox.OutboxEventType;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.redis.service.RedisUserInfoService;
import com.yeogong.demo.security.dtos.CustomUserDetail;
import com.yeogong.demo.util.annotation.EmailVerified;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class MemberServiceTest {

    @Mock private MemberPort memberPort;
    @Mock private RedisUserInfoService     redisUserInfoService;
    @Mock private PasswordEncoder          passwordEncoder;
    @Mock private OutboxEventPublisher outboxEventPublisher;
    @Mock private GenrePort genrePort;
    @Mock private MailService              mailService;
    @Mock private InquiryService           inquiryService;
    @Mock private MemberWithdrawalCleanupService memberWithdrawalCleanupService;
    @Mock private MemberStatusTransitionService  memberStatusTransitionService;
    @Mock private MemberWithdrawalEligibilityService memberWithdrawalEligibilityService;
    @Mock private PerformancePort performancePort;
    @Mock private BusinessAuthPort businessAuthPort;
    @Mock private MemberConsentService           memberConsentService;
    @Mock private IdentityVerificationService    identityVerificationService;
    @Mock private MemberCacheRefresher           memberCacheRefresher;

    @InjectMocks private MemberService memberService;

    private static final String WHITELIST_EMAIL     = "user@Test";
    private static final String NON_WHITELIST_EMAIL = "user@gmail.com";
    private static final Long   MEMBER_ID           = 1L;

    @BeforeEach
    void injectLazyFields() {
        // @Lazy @Autowired 필드는 @InjectMocks 생성자 주입 이후 수동으로 세팅
        ReflectionTestUtils.setField(memberService, "inquiryService", inquiryService);
        // readMeService()가 항상 호출하므로 기본값을 lenient로 미리 채워 둔다(task.md 추가 지시(2차) 4번) —
        // readMeService를 실제로 검증하지 않는 테스트에서는 이 스텁이 쓰이지 않아도 UnnecessaryStubbingException이
        // 나지 않게 lenient()를 쓴다.
        lenient().when(memberConsentService.getHistory(anyLong())).thenReturn(new ConsentHistoryResponse(List.of()));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    // ════════════════════════════════════════════════════════════════════
    //  create 테스트
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("create — 회원 가입")
    class CreateTests {

        @Test
        @DisplayName("이메일 인증 확인은 서비스 본문이 아니라 @EmailVerified(#request.email)가 트랜잭션 전에 처리한다")
        void create_emailVerificationDelegatedToAnnotation() throws NoSuchMethodException {
            EmailVerified annotation = MemberService.class
                    .getMethod("create", MemberCreateRequest.class).getAnnotation(EmailVerified.class);

            assertThat(annotation).isNotNull();
            assertThat(annotation.email()).isEqualTo("#request.email");
            assertThat(annotation.authCode()).isEmpty();
        }

        @Test
        @DisplayName("서비스 본문은 Redis 인증 플래그를 직접 조회하지 않는다")
        void create_doesNotTouchEmailVerificationFlag() {
            when(passwordEncoder.encode(anyString())).thenReturn("encoded_pw");
            when(memberPort.saveMember(any())).thenReturn(buildMember(WHITELIST_EMAIL, MemberStatus.COMPLETE));

            memberService.create(buildCreateRequest(WHITELIST_EMAIL));

            verify(redisUserInfoService, never()).checkAndDeleteEmailVerified(anyString());
        }

        @Test
        @DisplayName("이메일 인증 완료 + 화이트리스트 도메인 → COMPLETE 상태로 회원 저장, Slack 미발송")
        void create_emailVerified_whiteListDomain_savesAsComplete() {
            when(passwordEncoder.encode(anyString())).thenReturn("encoded_pw");

            Member saved = buildMember(WHITELIST_EMAIL, MemberStatus.COMPLETE);
            when(memberPort.saveMember(any())).thenReturn(saved);

            MemberResponse response = memberService.create(buildCreateRequest(WHITELIST_EMAIL));

            verify(memberPort).saveMember(
                    argThat(m -> m.getMemberStatus() == MemberStatus.COMPLETE
                            && m.getEmailWhiteList() != EmailWhiteList.NONE));
            verify(inquiryService, never()).createWithWriter(any(), any(), any(), any(), any());
            assertThat(response.getMemberStatus()).isEqualTo(MemberStatus.COMPLETE);
        }

        @Test
        @DisplayName("이메일 인증 완료 + 비화이트리스트 도메인 → 임시 자동승인으로 COMPLETE 상태로 저장(PENDING·Slack 보류)")
        void create_emailVerified_nonWhiteListDomain_savesAsCompleteViaTemporaryBypass() {
            when(passwordEncoder.encode(anyString())).thenReturn("encoded_pw");

            Member saved = buildMember(NON_WHITELIST_EMAIL, MemberStatus.COMPLETE);
            when(memberPort.saveMember(any())).thenReturn(saved);

            MemberResponse response = memberService.create(buildCreateRequest(NON_WHITELIST_EMAIL));

            verify(memberPort).saveMember(
                    argThat(m -> m.getMemberStatus() == MemberStatus.COMPLETE
                            && m.getEmailWhiteList() == EmailWhiteList.NONE));
            verify(inquiryService, never()).createWithWriter(any(), any(), any(), any(), any());
            assertThat(response.getMemberStatus()).isEqualTo(MemberStatus.COMPLETE);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  readMeService 테스트
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("readMeService — 내 정보 조회")
    class ReadMeTests {

        @Test
        @DisplayName("genre·area가 설정된 회원 → 응답에 genre 한글 값과 area가 포함된다")
        void readMe_withGenreAndArea_includesInResponse() {
            Member member = buildExistingMember();
            member.updateGenreAndRegion(List.of(GenreEntity.of(GenreType.MUSICAL)), Region.SEOUL);
            setUpSecurityContextWithMember(member);

            MemberResponse response = memberService.readMeService();

            assertThat(response.getGenres()).containsExactly(GenreType.MUSICAL);
            assertThat(response.getRegion()).isEqualTo(Region.SEOUL);
        }

        @Test
        @DisplayName("genre·area가 null인 회원 → 응답에도 빈 리스트와 null로 반환된다")
        void readMe_withNullGenreArea_returnsNull() {
            Member member = buildExistingMember(); // genre/area 기본값 null
            setUpSecurityContextWithMember(member);

            MemberResponse response = memberService.readMeService();

            assertThat(response.getGenres()).isEmpty();
            assertThat(response.getRegion()).isNull();
        }

        @Test
        @DisplayName("기본 회원 정보(닉네임·이메일·memberStatus)가 정확하게 반환된다")
        void readMe_returnsCorrectBasicInfo() {
            Member member = buildExistingMember();
            setUpSecurityContextWithMember(member);

            MemberResponse response = memberService.readMeService();

            assertThat(response.getNickName()).isEqualTo("기존닉네임");
            assertThat(response.getEmail()).isEqualTo("test@test.com");
            assertThat(response.getMemberStatus()).isEqualTo(MemberStatus.COMPLETE);
        }

        @Test
        @DisplayName("genre가 MUSICAL(뮤지컬)이면 응답에 '뮤지컬'이 반환된다")
        void readMe_genreMUSICAL_returnsKoreanValue() {
            Member member = buildExistingMember();
            member.updateGenreAndRegion(List.of(GenreEntity.of(GenreType.MUSICAL)), null);
            setUpSecurityContextWithMember(member);

            MemberResponse response = memberService.readMeService();

            assertThat(response.getGenres()).containsExactly(GenreType.MUSICAL);
        }

        @Test
        @DisplayName("캐시에서 복원된 회원(SecurityContext)을 그대로 쓰고 DB에서 다시 조회하지 않는다")
        void readMe_usesCachedMember_withoutRefetch() {
            Member member = buildExistingMember();
            member.updateGenreAndRegion(List.of(GenreEntity.of(GenreType.MUSICAL)), null);
            setUpSecurityContextWithMember(member);

            memberService.readMeService();

            verify(memberPort, never()).findById(anyLong());
        }

        @Test
        @DisplayName("회원 유형과 무관하게 businessAuthRepository를 조회하지 않는다 — Member 엔티티 정보만 반환한다")
        void readMe_neverQueriesBusinessAuthRepository() {
            Member creator = buildCreatorMember();
            setUpSecurityContextWithMember(creator);

            memberService.readMeService();

            verify(businessAuthPort, never()).findByMemberIdAndDeletedFalse(any());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  updateMember 테스트
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("updateMember — 회원 정보 수정")
    class UpdateMemberTests {

        @Test
        @DisplayName("관객 → name/phoneNumber 직접 입력이 반영되고 응답에 name이 실린다")
        void updateMember_audience_contactInfoApplied() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));
            MemberUpdateRequest request = buildUpdateRequest("새닉네임", null, null);
            ReflectionTestUtils.setField(request, "name", " 홍길동 ");
            ReflectionTestUtils.setField(request, "phoneNumber", "01012345678");

            MemberResponse response = memberService.updateMember(request);

            assertThat(response.getName()).isEqualTo("홍길동");
            assertThat(response.getPhoneNumber()).isEqualTo("01012345678");
        }

        @Test
        @DisplayName("관객이 아닌 회원(창작자)이 name/phoneNumber를 보내면 거부한다")
        void updateMember_creator_contactInfoRejected() {
            setUpSecurityContext(MEMBER_ID);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(buildCreatorMember()));
            MemberUpdateRequest request = buildUpdateRequest("새닉네임", null, null);
            ReflectionTestUtils.setField(request, "phoneNumber", "01012345678");

            assertThatThrownBy(() -> memberService.updateMember(request))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("관객만");
        }

        @Test
        @DisplayName("nickName 은 항상 업데이트, null 선택 필드(gender·profileUrl)는 기존 값 유지")
        void updateMember_nullOptionalFields_onlyNickNameUpdated() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));

            MemberResponse response = memberService.updateMember(
                    buildUpdateRequest("새닉네임", null, null));

            assertThat(response.getNickName()).isEqualTo("새닉네임");
            assertThat(response.getGender()).isEqualTo(Gender.MALE);
            assertThat(response.getProfileUrl()).isEqualTo("existing-url");
        }

        @Test
        @DisplayName("nickName·gender·profileUrl 모두 제공 → 전부 업데이트")
        void updateMember_basicFieldsProvided_allUpdated() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));

            MemberResponse response = memberService.updateMember(
                    buildUpdateRequest("새닉네임", Gender.FEMALE, "new-profile-url"));

            assertThat(response.getNickName()).isEqualTo("새닉네임");
            assertThat(response.getGender()).isEqualTo(Gender.FEMALE);
            assertThat(response.getProfileUrl()).isEqualTo("new-profile-url");
        }

        @Test
        @DisplayName("gender null → gender 기존 값(MALE) 유지")
        void updateMember_genderNull_genderPreserved() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));

            MemberResponse response = memberService.updateMember(
                    buildUpdateRequest("새닉네임", null, null));

            assertThat(response.getGender()).isEqualTo(Gender.MALE);
        }

        @Test
        @DisplayName("profileImageUrl null → profileUrl 변경 없음")
        void updateMember_profileImageUrlNull_profileUrlUnchanged() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));

            MemberResponse response = memberService.updateMember(
                    buildUpdateRequest("새닉네임", Gender.MALE, null));

            assertThat(response.getProfileUrl()).isEqualTo("existing-url");
        }

        @Test
        @DisplayName("profileImageUrl 제공 → profileUrl 업데이트")
        void updateMember_profileImageUrlProvided_profileUrlUpdated() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));

            MemberResponse response = memberService.updateMember(
                    buildUpdateRequest("새닉네임", Gender.MALE, "brand-new-url"));

            assertThat(response.getProfileUrl()).isEqualTo("brand-new-url");
        }

        // ── 알림 설정(orderNotificationEnabled / emailNotificationEnabled / eventBenefitPushEnabled) 테스트 ──

        @Test
        @DisplayName("세 알림 토글 전부 null → 기존 값(true) 유지")
        void updateMember_notificationFieldsNull_defaultsPreserved() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));

            MemberResponse response = memberService.updateMember(
                    buildUpdateRequest("새닉네임", null, null));

            assertThat(response.getOrderNotificationEnabled()).isTrue();
            assertThat(response.getEmailNotificationEnabled()).isTrue();
            assertThat(response.getEventBenefitPushEnabled()).isTrue();
        }

        @Test
        @DisplayName("세 토글이 각각 다른 값이면 독립적으로 반영된다")
        void updateMember_notificationFieldsProvided_updatedIndependently() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));

            MemberUpdateRequest request = buildUpdateRequest("새닉네임", null, null);
            ReflectionTestUtils.setField(request, "orderNotificationEnabled", false);
            ReflectionTestUtils.setField(request, "emailNotificationEnabled", true);
            ReflectionTestUtils.setField(request, "eventBenefitPushEnabled", false);

            MemberResponse response = memberService.updateMember(request);

            assertThat(response.getOrderNotificationEnabled()).isFalse();
            assertThat(response.getEmailNotificationEnabled()).isTrue();
            assertThat(response.getEventBenefitPushEnabled()).isFalse();
        }

        // ── genre / area 테스트 ──────────────────────────────────────

        @Test
        @DisplayName("genre·area null 요청 → genre·area 변경 없이 null 유지")
        void updateMember_nullGenreArea_notUpdated() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember(); // genre/area 기본값 null
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));

            MemberResponse response = memberService.updateMember(
                    buildUpdateRequest("새닉네임", null, null, null, null));

            assertThat(response.getGenres()).isEmpty();
            assertThat(response.getRegion()).isNull();
        }

        @Test
        @DisplayName("genre enum 값 제공 → GenreEntity로 변환되어 저장, 응답에 한글 값 반환")
        void updateMember_genreProvided_savesAndReturnsKoreanValue() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));
            when(genrePort.findByGenreType(GenreType.MUSICAL)).thenReturn(Optional.of(GenreEntity.of(GenreType.MUSICAL)));

            MemberResponse response = memberService.updateMember(
                    buildUpdateRequest("새닉네임", null, null, addGenreUpdate(GenreType.MUSICAL), null));

            assertThat(response.getGenres()).containsExactly(GenreType.MUSICAL);
            assertThat(response.getRegion()).isNull();
        }

        @Test
        @DisplayName("area 제공 → 그대로 저장 및 반환")
        void updateMember_areaProvided_updatesArea() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));

            MemberResponse response = memberService.updateMember(
                    buildUpdateRequest("새닉네임", null, null, null, Region.SEOUL));

            assertThat(response.getGenres()).isEmpty();
            assertThat(response.getRegion()).isEqualTo(Region.SEOUL);
        }

        @Test
        @DisplayName("genre·area 모두 제공 → 둘 다 업데이트")
        void updateMember_genreAndAreaBothProvided_bothUpdated() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));
            when(genrePort.findByGenreType(GenreType.MUSICAL)).thenReturn(Optional.of(GenreEntity.of(GenreType.MUSICAL)));

            MemberResponse response = memberService.updateMember(
                    buildUpdateRequest("새닉네임", null, null, addGenreUpdate(GenreType.MUSICAL), Region.BUSAN));

            assertThat(response.getGenres()).containsExactly(GenreType.MUSICAL);
            assertThat(response.getRegion()).isEqualTo(Region.BUSAN);
        }

        @Test
        @DisplayName("기존 genre·area가 있을 때 null 요청 → 기존 값 유지")
        void updateMember_existingGenreArea_nullRequest_preservesExisting() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            existing.updateGenreAndRegion(List.of(GenreEntity.of(GenreType.MUSICAL)), Region.SEOUL);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));

            MemberResponse response = memberService.updateMember(
                    buildUpdateRequest("새닉네임", null, null, null, null));

            assertThat(response.getGenres()).containsExactly(GenreType.MUSICAL);   // 기존 값 유지
            assertThat(response.getRegion()).isEqualTo(Region.SEOUL); // 기존 값 유지
        }

        @Test
        @DisplayName("updateMember 호출 시 커밋 직후 캐시 즉시 갱신이 요청된다")
        void updateMember_refreshesCacheAfterCommit() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));

            memberService.updateMember(buildUpdateRequest("새닉네임", null, null));

            verify(memberCacheRefresher).refreshAfterCommit(MEMBER_ID);
        }

        @Test
        @DisplayName("기존 장르 3개인데 새 장르를 추가하면 총 4개 초과로 예외를 던지고 이벤트 미발행")
        void updateMember_genreExceedsLimit_doesNotPublishEvent() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            existing.updateGenreAndRegion(
                    List.of(GenreEntity.of(GenreType.MUSICAL),
                            GenreEntity.of(GenreType.CHILDREN_FAMILY),
                            GenreEntity.of(GenreType.SCHOOL)),
                    null);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));
            // PLAY("연극")는 기존 목록에 없으므로 toAdd에 포함 → total=4 > 3 → 예외
            when(genrePort.findByGenreType(GenreType.PLAY))
                    .thenReturn(Optional.of(GenreEntity.of(GenreType.PLAY)));

            MemberUpdateRequest request =
                    buildUpdateRequest("새닉네임", null, null, addGenreUpdate(GenreType.PLAY), null);

            assertThatThrownBy(() -> memberService.updateMember(request))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("3개");

            verify(outboxEventPublisher, never()).publish(any(), any());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  changePassword 테스트 — 로그인한 회원이 이메일 인증 없이 현재 비밀번호 확인만으로 변경
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("changePassword — 비밀번호 변경(로그인 상태)")
    class ChangePasswordTests {

        private static final String CURRENT_PASSWORD = "oldPassword123!";
        private static final String NEW_PASSWORD = "newPassword123!";
        private static final String REFRESH_TOKEN = "device-refresh-token";

        @Test
        @DisplayName("현재 비밀번호가 일치하면 새 비밀번호로 인코딩되어 저장된다 — 캐시가 쓰지 않는 필드라 이벤트는 발행하지 않는다")
        void changePassword_validCurrentPassword_updatesPasswordWithoutPublishingEvent() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            ReflectionTestUtils.setField(existing, "password", "encoded_old_pw");
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));
            when(passwordEncoder.matches(CURRENT_PASSWORD, "encoded_old_pw")).thenReturn(true);
            when(passwordEncoder.encode(NEW_PASSWORD)).thenReturn("encoded_new_pw");

            memberService.changePassword(new PasswordChangeRequest(CURRENT_PASSWORD, NEW_PASSWORD, null), REFRESH_TOKEN);

            assertThat(existing.getPassword()).isEqualTo("encoded_new_pw");
            verify(outboxEventPublisher, never()).publish(any(), any());
        }

        @Test
        @DisplayName("비밀번호를 바꾸면 모든 기기 세션을 끊는다")
        void changePassword_logsOutAllDevices() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            ReflectionTestUtils.setField(existing, "password", "encoded_old_pw");
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));
            when(passwordEncoder.matches(CURRENT_PASSWORD, "encoded_old_pw")).thenReturn(true);
            when(passwordEncoder.encode(NEW_PASSWORD)).thenReturn("encoded_new_pw");

            memberService.changePassword(new PasswordChangeRequest(CURRENT_PASSWORD, NEW_PASSWORD, null), REFRESH_TOKEN);

            verify(redisUserInfoService).logOutAllDevices(existing.getId());
        }

        @Test
        @DisplayName("현재 비밀번호가 일치하지 않으면 IllegalArgumentException 발생, 이벤트 미발행")
        void changePassword_wrongCurrentPassword_throwsIllegalArgumentException() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            ReflectionTestUtils.setField(existing, "password", "encoded_old_pw");
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));
            when(passwordEncoder.matches(CURRENT_PASSWORD, "encoded_old_pw")).thenReturn(false);
            when(redisUserInfoService.incrementPasswordChangeFailCount(MEMBER_ID)).thenReturn(2L);

            assertThatThrownBy(() -> memberService.changePassword(
                    new PasswordChangeRequest(CURRENT_PASSWORD, NEW_PASSWORD, null), REFRESH_TOKEN))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("일치하지 않습니다")
                    .hasMessageContaining("3회 남았습니다");

            assertThat(existing.getPassword()).isEqualTo("encoded_old_pw");
            verify(redisUserInfoService, never()).logOutSession(anyLong(), anyString());
            verify(outboxEventPublisher, never()).publish(any(), any());
        }

        @Test
        @DisplayName("현재 비밀번호 5회째 실패 → 요청한 기기 세션만 로그아웃하고 PasswordChangeLockedException, 계정 동결은 없다")
        void changePassword_fifthFailure_logsOutOnlyThisDevice() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            ReflectionTestUtils.setField(existing, "password", "encoded_old_pw");
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));
            when(passwordEncoder.matches(CURRENT_PASSWORD, "encoded_old_pw")).thenReturn(false);
            when(redisUserInfoService.incrementPasswordChangeFailCount(MEMBER_ID)).thenReturn(0L);

            assertThatThrownBy(() -> memberService.changePassword(
                    new PasswordChangeRequest(CURRENT_PASSWORD, NEW_PASSWORD, null), REFRESH_TOKEN))
                    .isInstanceOf(com.yeogong.demo.exception.PasswordChangeLockedException.class);

            verify(redisUserInfoService).logOutSession(MEMBER_ID, REFRESH_TOKEN);
            verify(redisUserInfoService, never()).logOutAllDevices(anyLong());
            assertThat(existing.getMemberStatus()).isNotEqualTo(MemberStatus.FROZEN);
        }

        @Test
        @DisplayName("성공하면 현재 비밀번호 실패 횟수를 초기화한다")
        void changePassword_success_resetsFailCount() {
            setUpSecurityContext(MEMBER_ID);
            Member existing = buildExistingMember();
            ReflectionTestUtils.setField(existing, "password", "encoded_old_pw");
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(existing));
            when(passwordEncoder.matches(CURRENT_PASSWORD, "encoded_old_pw")).thenReturn(true);
            when(passwordEncoder.encode(NEW_PASSWORD)).thenReturn("encoded_new_pw");

            memberService.changePassword(new PasswordChangeRequest(CURRENT_PASSWORD, NEW_PASSWORD, null), REFRESH_TOKEN);

            verify(redisUserInfoService).resetPasswordChangeFailCount(MEMBER_ID);
        }

        @Test
        @DisplayName("소셜 로그인 계정이면 IllegalArgumentException 발생, 현재 비밀번호 비교 자체를 하지 않는다")
        void changePassword_oauthMember_throwsIllegalArgumentException() {
            setUpSecurityContext(MEMBER_ID);
            Member oauthMember = buildCreatorMember();
            ReflectionTestUtils.setField(oauthMember, "loginType", LoginType.KAKAO);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(oauthMember));

            assertThatThrownBy(() -> memberService.changePassword(
                    new PasswordChangeRequest(CURRENT_PASSWORD, NEW_PASSWORD, null), REFRESH_TOKEN))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("소셜 로그인");

            verify(passwordEncoder, never()).matches(any(), any());
            verify(outboxEventPublisher, never()).publish(any(), any());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  requestAuth 테스트
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("requestAuth — 본인인증 요청")
    class RequestAuthTests {

        @Test
        @DisplayName("인증된 회원 → 서버가 UUID를 생성해 Redis에 저장하고 응답을 반환한다")
        void requestAuth_authenticated_savesUuidAndReturnsResponse() {
            setUpSecurityContext(MEMBER_ID);

            AuthVerificationResponse response = memberService.requestAuth();

            // memberId 일치
            assertThat(response.memberId()).isEqualTo(MEMBER_ID);
            // UUID가 비어있지 않고, 올바른 UUID 형식
            assertThat(response.identityVerificationId()).isNotBlank();
            assertThatCode(() -> UUID.fromString(response.identityVerificationId()))
                    .doesNotThrowAnyException();

            // Redis에 동일한 uuid로 저장됐는지 확인
            ArgumentCaptor<String> uuidCaptor = ArgumentCaptor.forClass(String.class);
            verify(redisUserInfoService)
                    .saveIdentityVerification(eq(MEMBER_ID), uuidCaptor.capture());
            assertThat(uuidCaptor.getValue()).isEqualTo(response.identityVerificationId());
        }

        @Test
        @DisplayName("관객도 본인인증을 요청할 수 있다 — UUID를 Redis에 저장한다")
        void requestAuth_audience_isAllowed() {
            Member audience = buildExistingMember();
            setUpSecurityContextWithMember(audience);

            AuthVerificationResponse response = memberService.requestAuth();

            verify(redisUserInfoService).saveIdentityVerification(audience.getId(), response.identityVerificationId());
        }

        @Test
        @DisplayName("매 호출마다 서로 다른 UUID가 생성된다")
        void requestAuth_calledTwice_generatesDifferentUuids() {
            setUpSecurityContext(MEMBER_ID);

            AuthVerificationResponse first  = memberService.requestAuth();
            AuthVerificationResponse second = memberService.requestAuth();

            assertThat(first.identityVerificationId())
                    .isNotEqualTo(second.identityVerificationId());
        }

        @Test
        @DisplayName("비인증 상태(SecurityContext 없음) → RuntimeException을 던진다")
        void requestAuth_unauthenticated_throwsRuntimeException() {
            SecurityContextHolder.clearContext();

            assertThatThrownBy(() -> memberService.requestAuth())
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("로그인이 필요합니다");

            verify(redisUserInfoService, never()).saveIdentityVerification(any(), anyString());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  checkAuth 테스트 — 본인인증/이메일 찾기 자체 로직은 IdentityVerificationServiceTest가 검증한다.
    //  여기서는 purpose 분기와, 회원을 DB에서 다시 조회하지 않고 SecurityContext 값을 그대로 넘기는지만 본다.
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("checkAuth — IdentityVerificationService 위임")
    class CheckAuthTests {

        private static final String STORED_UUID = "aaaabbbb-cccc-dddd-eeee-ffffffffffff";

        @Test
        @DisplayName("비인증 상태 → RuntimeException을 던지고 본인인증을 위임하지 않는다")
        void checkAuth_unauthenticated_throwsRuntimeException() {
            SecurityContextHolder.clearContext();

            assertThatThrownBy(() -> memberService.checkAuth(buildAuthVerificationRequest(STORED_UUID)))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("로그인이 필요합니다");

            verifyNoInteractions(identityVerificationService);
        }

        @Test
        @DisplayName("SecurityContext의 회원을 DB 재조회 없이 그대로 verifyIdentity에 넘긴다")
        void checkAuth_delegatesSecurityMemberWithoutRefetch() {
            Member authMember = mock(Member.class);
            Authentication auth = mock(Authentication.class);
            when(auth.isAuthenticated()).thenReturn(true);
            when(auth.getPrincipal()).thenReturn(new CustomUserDetail(authMember));
            SecurityContext ctx = mock(SecurityContext.class);
            when(ctx.getAuthentication()).thenReturn(auth);
            SecurityContextHolder.setContext(ctx);

            AuthCheckResponse response = memberService.checkAuth(buildAuthVerificationRequest(STORED_UUID));

            verify(identityVerificationService).verifyIdentity(authMember, STORED_UUID);
            verify(memberPort, never()).findById(anyLong());
            assertThat(response).isEqualTo(AuthCheckResponse.empty());
        }

        @Test
        @DisplayName("관객도 본인인증 확인을 위임한다")
        void checkAuth_audience_delegates() {
            Member audience = buildExistingMember();
            setUpSecurityContextWithMember(audience);

            memberService.checkAuth(buildAuthVerificationRequest(STORED_UUID));

            verify(identityVerificationService).verifyIdentity(audience, STORED_UUID);
        }

        @Test
        @DisplayName("purpose=EMAIL_FIND면 로그인 없이 findEmailByIdentity로 위임하고 그 결과를 그대로 반환한다")
        void checkAuth_emailFind_delegatesToFindEmailByIdentity() {
            SecurityContextHolder.clearContext();
            AuthCheckResponse expected = new AuthCheckResponse("found@test.com");
            when(identityVerificationService.findEmailByIdentity("email-find-uuid")).thenReturn(expected);

            AuthCheckResponse response = memberService.checkAuth(buildEmailFindRequest("email-find-uuid"));

            assertThat(response).isSameAs(expected);
            verify(identityVerificationService, never()).verifyIdentity(any(), any());
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  delete — 회원 탈퇴 제약 테스트
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("delete — 회원 탈퇴 제약")
    class DeleteTests {

        @Test
        @DisplayName("탈퇴 제한 사유가 있으면 예외가 그대로 전파되고 상태 전이·개인 데이터 삭제·이벤트 발행을 하지 않는다")
        void delete_notWithdrawable_stopsBeforeAnyChange() {
            Member member = buildExistingMember();
            setUpSecurityContextWithMember(member);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(member));
            WithdrawalEligibilityResponse blocked = WithdrawalEligibilityResponse.of(List.of(
                    new WithdrawalEligibilityResponse.BlockReason(WithdrawalBlockReason.UPCOMING_TICKET,
                            "관람 예정인 티켓이 있어 탈퇴할 수 없습니다.", LocalDate.now().plusDays(3))));
            doThrow(new WithdrawalNotAllowedException("관람 예정인 티켓이 있어 탈퇴할 수 없습니다.", blocked))
                    .when(memberWithdrawalEligibilityService).assertWithdrawable(member);

            assertThatThrownBy(() -> memberService.delete())
                    .isInstanceOf(WithdrawalNotAllowedException.class);

            verify(memberStatusTransitionService, never()).transition(any(), any());
            verify(memberWithdrawalCleanupService, never()).deletePersonalData(any());
            verify(outboxEventPublisher, never()).publish(any(), any());
        }

        @Test
        @DisplayName("탈퇴 시 연결된 BusinessAuth를 memberId로 조회해 soft-delete한다 (Member와 JPA 연관관계 없이 조회로 대체)")
        void delete_softDeletesBusinessAuthsFoundByMemberId() {
            Member creator = buildCreatorMember();
            setUpSecurityContextWithMember(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            BusinessAuth businessAuth = BusinessAuth.builder()
                    .memberId(MEMBER_ID)
                    .build();
            when(businessAuthPort.findAllByMemberId(MEMBER_ID)).thenReturn(List.of(businessAuth));

            memberService.delete();

            assertThat(businessAuth.getDeleted()).isTrue();
        }

        @Test
        @DisplayName("탈퇴 요청 시 개인 데이터 삭제를 요청 트랜잭션 안에서 바로 호출한다 — member row 삭제는 MQ 후처리 몫")
        void delete_deletesPersonalDataImmediately() {
            Member member = buildExistingMember();
            setUpSecurityContextWithMember(member);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(member));

            memberService.delete();

            verify(memberWithdrawalCleanupService).deletePersonalData(MEMBER_ID);
            verify(memberWithdrawalCleanupService, never()).purgeMember(any());
            verify(memberStatusTransitionService).transition(member, MemberEvent.DELETE);
        }

        // ────────────────────────────────────────────────────────────────
        //  UserDelEvent.markPartnerWithdrawn — MQ 컨슈머의 DB 재조회를 없애기 위해
        //  발행 시점에 미리 계산해 이벤트에 실어 보내는 플래그
        // ────────────────────────────────────────────────────────────────

        @Test
        @DisplayName("사업자 인증을 등록했던 creator면 markPartnerWithdrawn=true로 발행한다")
        void delete_businessCreatorWithBusinessAuth_publishesArchivePartnerTrue() {
            Member creator = buildCreatorMember();
            setUpSecurityContextWithMember(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            BusinessAuth businessAuth = BusinessAuth.builder()
                    .memberId(MEMBER_ID)
                    .build();
            when(businessAuthPort.findAllByMemberId(MEMBER_ID)).thenReturn(List.of(businessAuth));

            memberService.delete();

            ArgumentCaptor<UserDelEvent> captor = ArgumentCaptor.forClass(UserDelEvent.class);
            verify(outboxEventPublisher).publish(eq(OutboxEventType.MEMBER_DELETE), captor.capture());
            assertThat(captor.getValue().markPartnerWithdrawn()).isTrue();
        }

        @Test
        @DisplayName("대학교 이메일(EmailWhiteList) creator도 계좌 인증을 등록했다면 일반 creator와 동일하게 markPartnerWithdrawn=true로 발행한다")
        void delete_universityCreatorWithBusinessAuth_publishesArchivePartnerTrue() {
            Member universityCreator = buildUniversityCreatorMember();
            setUpSecurityContextWithMember(universityCreator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(universityCreator));
            BusinessAuth businessAuth = BusinessAuth.builder()
                    .memberId(MEMBER_ID)
                    .build();
            when(businessAuthPort.findAllByMemberId(MEMBER_ID)).thenReturn(List.of(businessAuth));

            memberService.delete();

            ArgumentCaptor<UserDelEvent> captor = ArgumentCaptor.forClass(UserDelEvent.class);
            verify(outboxEventPublisher).publish(eq(OutboxEventType.MEMBER_DELETE), captor.capture());
            assertThat(captor.getValue().markPartnerWithdrawn()).isTrue();
        }

        @Test
        @DisplayName("creator이지만 사업자 인증을 등록한 적이 없으면 markPartnerWithdrawn=false로 발행한다")
        void delete_businessCreatorWithoutBusinessAuth_publishesArchivePartnerFalse() {
            Member creator = buildCreatorMember();
            setUpSecurityContextWithMember(creator);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(creator));
            when(businessAuthPort.findAllByMemberId(MEMBER_ID)).thenReturn(List.of());

            memberService.delete();

            ArgumentCaptor<UserDelEvent> captor = ArgumentCaptor.forClass(UserDelEvent.class);
            verify(outboxEventPublisher).publish(eq(OutboxEventType.MEMBER_DELETE), captor.capture());
            assertThat(captor.getValue().markPartnerWithdrawn()).isFalse();
        }

        @Test
        @DisplayName("관객(AUDIENCE)이면 markPartnerWithdrawn=false로 발행한다")
        void delete_audience_publishesArchivePartnerFalse() {
            Member member = buildExistingMember();
            setUpSecurityContextWithMember(member);
            when(memberPort.findById(MEMBER_ID)).thenReturn(Optional.of(member));

            memberService.delete();

            ArgumentCaptor<UserDelEvent> captor = ArgumentCaptor.forClass(UserDelEvent.class);
            verify(outboxEventPublisher).publish(eq(OutboxEventType.MEMBER_DELETE), captor.capture());
            assertThat(captor.getValue().markPartnerWithdrawn()).isFalse();
        }
    }

    // ──────────────── 헬퍼 ────────────────

    private void setUpSecurityContext(Long memberId) {
        Member authMember = mock(Member.class);
        when(authMember.getId()).thenReturn(memberId);
        // 본인인증(IDENTITY)은 창작자/마스터만 허용 — requestAuth 테스트가 이 컨텍스트를 그대로 쓴다.
        lenient().when(authMember.getMemberType()).thenReturn(MemberType.CREATOR);
        CustomUserDetail userDetail = new CustomUserDetail(authMember);

        Authentication auth = mock(Authentication.class);
        when(auth.isAuthenticated()).thenReturn(true);
        when(auth.getPrincipal()).thenReturn(userDetail);

        SecurityContext ctx = mock(SecurityContext.class);
        when(ctx.getAuthentication()).thenReturn(auth);
        SecurityContextHolder.setContext(ctx);
    }

    /** 실제 Member 객체를 SecurityContext에 주입 (readMeService 테스트용) */
    private void setUpSecurityContextWithMember(Member member) {
        CustomUserDetail userDetail = new CustomUserDetail(member);

        Authentication auth = mock(Authentication.class);
        lenient().when(auth.isAuthenticated()).thenReturn(true);
        when(auth.getPrincipal()).thenReturn(userDetail);

        SecurityContext ctx = mock(SecurityContext.class);
        when(ctx.getAuthentication()).thenReturn(auth);
        SecurityContextHolder.setContext(ctx);
    }

    private Member buildExistingMember() {
        Member member = Member.builder()
                .email("test@test.com")
                .nickName("기존닉네임")
                .gender(Gender.MALE)
                .year(1990)
                .month(5)
                .day(10)
                .profileUrl("existing-url")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
        ReflectionTestUtils.setField(member, "id", MEMBER_ID);
        return member;
    }

    private Member buildCreatorMember() {
        Member member = Member.builder()
                .email("creator@test.com")
                .nickName("창작자")
                .gender(Gender.MALE)
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.CREATOR)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
        ReflectionTestUtils.setField(member, "id", MEMBER_ID);
        return member;
    }

    /** 대학교 이메일(동아리 등) creator — EmailWhiteList가 NONE이 아니라 사업자 인증 대상에서 제외된다. */
    private Member buildUniversityCreatorMember() {
        Member member = Member.builder()
                .email("creator@university.ac.kr")
                .nickName("동아리창작자")
                .gender(Gender.MALE)
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.CREATOR)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.test)
                .build();
        ReflectionTestUtils.setField(member, "id", MEMBER_ID);
        return member;
    }

    /** 기본 updateRequest (year/month/day 제외 - 본인인증 시 별도 처리) */
    private MemberUpdateRequest buildUpdateRequest(String nickName, Gender gender, String profileImageUrl) {
        MemberUpdateRequest req = new MemberUpdateRequest();
        ReflectionTestUtils.setField(req, "nickName",        nickName);
        ReflectionTestUtils.setField(req, "gender",          gender);
        ReflectionTestUtils.setField(req, "profileImageUrl", profileImageUrl);
        return req;
    }

    /** genre·region 포함 updateRequest */
    private MemberUpdateRequest buildUpdateRequest(String nickName, Gender gender, String profileImageUrl,
                                                    GenreUpdateRequest genreUpdate, Region region) {
        MemberUpdateRequest req = buildUpdateRequest(nickName, gender, profileImageUrl);
        ReflectionTestUtils.setField(req, "genreUpdate", genreUpdate);
        ReflectionTestUtils.setField(req, "region", region);
        return req;
    }

    private GenreUpdateRequest addGenreUpdate(GenreType... types) {
        GenreUpdateRequest req = new GenreUpdateRequest();
        ReflectionTestUtils.setField(req, "addGenres", List.of(types));
        return req;
    }

    private MemberCreateRequest buildCreateRequest(String email) {
        MemberCreateRequest req = new MemberCreateRequest();
        ReflectionTestUtils.setField(req, "email",    email);
        ReflectionTestUtils.setField(req, "nickName", "테스트유저");
        ReflectionTestUtils.setField(req, "password", "testpass123");
        return req;
    }

    private AuthVerificationRequest buildAuthVerificationRequest(String identityVerificationId) {
        return new AuthVerificationRequest(null, identityVerificationId);
    }

    private AuthVerificationRequest buildEmailFindRequest(String identityVerificationId) {
        return new AuthVerificationRequest(AuthPurpose.EMAIL_FIND, identityVerificationId);
    }

    private Member buildMember(String email, MemberStatus status) {
        return Member.builder()
                .email(email)
                .nickName("테스트유저")
                .password("encoded_pw")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.CREATOR)
                .memberStatus(status)
                .emailWhiteList(status == MemberStatus.COMPLETE ? EmailWhiteList.test : EmailWhiteList.NONE)
                .build();
    }
}

