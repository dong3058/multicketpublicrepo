package com.yeogong.demo.member.domain.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.yeogong.demo.exception.AccessForbiddenException;
import com.yeogong.demo.exception.NonMemberException;
import com.yeogong.demo.genre.GenreAssociation;
import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.member.domain.*;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenConverter;
import com.yeogong.demo.util.crypto.PhoneNumberConverter;
import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.*;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.BatchSize;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Getter
@NoArgsConstructor
public class Member extends BaseTime {

    private static final int MAX_GENRE_COUNT = 3;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String password;
    private String nickName;
    @Column(unique = true)
    private String email;
    private String profileUrl;
    @Enumerated(EnumType.STRING)
    private Gender gender;
    @Enumerated(EnumType.STRING)
    private LoginType loginType;
    @Enumerated(EnumType.STRING)
    private MemberType memberType;
    private Integer year;
    private Integer month;
    private Integer day;
    private LocalDateTime lastLoginAt;
    private String providerId;
    @Enumerated(EnumType.STRING)
    private EmailWhiteList emailWhiteList;
    @Enumerated(EnumType.STRING)
    private MemberStatus memberStatus;
    // 사용자 확인 결과 — Area는 KOPIS 원본 데이터를 그대로 보존하는 Performance 전용 값이고,
    // 그 외(회원 선호 지역 등)는 전부 Region을 쓰기로 했다. 컬럼도 area에서 region으로 이름을
    // 맞춰 바꿨다(081-area-to-region-cleanup.sql, 옛 GWANGJU/JEONNAM 값은 GWANGJU_JEONNAM으로 통합).
    @Enumerated(EnumType.STRING)
    private Region region;
    private Boolean authCheck = false;
    private LocalDateTime authCheckAt;
    @Convert(converter = PhoneNumberConverter.class)
    private String phoneNumber;
    @Column(unique = true)
    private String ciHash;

    /**
     * OAuth provider(구글/카카오/네이버/애플)가 로그인 시 내려준 refresh_token — 회원 탈퇴 시 provider
     * unlink({@code MemberOAuthUnlinkService})에 쓰인다. {@link OAuthRefreshTokenConverter}로
     * 암호화 저장되며, {@code LoginType.LOCAL} 회원은 항상 {@code null}이다. 새로운 값이 없을 때(구글의
     * "재동의 없는 재로그인" 등)는 기존 저장값을 유지해야 하므로, 갱신은 반드시
     * {@link #updateProviderRefreshToken(String)}을 통해서만 한다 — 필드에 직접 대입하지 않는다.
     */
    @Convert(converter = OAuthRefreshTokenConverter.class)
    @Column(columnDefinition = "TEXT")
    private String providerRefreshToken;

    /**
     * 본인인증(PortOne)에서 검증된 실명 — 닉네임({@code nickName}, 자기신고·자유 변경)과 별개다.
     * {@code IdentityVerificationService.verifyIdentity()}가 채우며, creator의 계좌 인증({@code BusinessAuthService})이
     * 요청된 예금주명과 이 값이 일치하는지 확인하는 데 쓰인다.
     */
    private String name;

    /**
     * creator 계좌/파트너 인증({@code BusinessAuthService#submit}) 완료 여부 — {@code authCheck}(개인
     * 본인인증 게이트)와는 별개의 플래그로, 계좌 인증 신규 제출이 성공하면 {@link #completeBusinessAuth()}가
     * {@code true}로 세팅한다. AUDIENCE/MASTER 회원에게는 애초에 의미가 없는 값이라 항상 {@code false}다.
     *
     * <p><b>임시 조치(task.md, "KG이니시스 API 임시 비활성화" 항목):</b> 원래 기본값은(memberType과
     * 무관하게) {@code false}였다. {@code BusinessAuthController}가 KG이니시스 계좌인증 프로세스
     * 자체를 막아둔 동안에는 이 값으로 실제 인증 완료 여부를 더 이상 구분할 수 없으므로, 이 기간에는
     * 신규 <b>creator</b> 회원에 한해 기본값을 {@code true}로 바꾸고(생성자 참고) 기존 creator도
     * 마이그레이션(076-...)으로 일괄 {@code true}로 채웠다 — 계좌 인증 완료 게이트
     * ({@code @RequireBusinessAuth}, 공연 등록 등)가 막히지 않게 하기 위해서다(task.md 3번). AUDIENCE/
     * MASTER는 이 게이트 대상이 아니므로 이 임시 조치와 무관하게 계속 {@code false}로 생성된다(원래
     * memberType 구분 없이 전체 회원에게 {@code true}가 적용되던 버그를 이후 세션에서 바로잡음). 같은
     * 이유로 {@link #resetBusinessAuthCompleted()}도 이 기간 동안은 실제로 되돌리지 않는다 — 되돌리면
     * 막혀 있는 재인증 절차로는 다시 {@code true}로 만들 방법이 없어 영구히 막히기 때문이다.</p>
     */
    private Boolean businessAuthCompleted = false;

    /**
     * 주문 관련 알림(FCM 푸시) 수신 동의 여부 — 기본값 {@code true}. {@code FcmService.sendTicketNotificationsFromMq}가
     * 발송 직전 이 값이 {@code true}인 회원에게만 실제로 전송한다. 값 자체를
     * 지우는 것과는 별개로, 토큰(FcmToken)은 이 플래그와 무관하게 계속 등록/갱신된다 — 알림을 다시
     * 켰을 때 곧바로 기존 토큰으로 발송이 재개되게 하기 위함이다.
     *
     * <p>원래 이름은 {@code notificationEnabled}였다 — 알림 설정을 "주문 관련 알림 수신 / 이벤트-혜택
     * 푸시 수신 / 이메일 알림 수신" 3가지로 분리하면서, 지금까지의 FCM 푸시가 사실상 전부 주문(티켓)
     * 상태 알림이었으므로 그 의미를 명확히 하기 위해 이 이름으로 바꿨다. 이벤트-혜택 푸시는 그 시점엔
     * 발송 경로 자체가 없어 제외했었고 {@link #emailNotificationEnabled}만 먼저 신설했다 —
     * {@link #eventBenefitPushEnabled}가 그 나머지다.</p>
     */
    private Boolean orderNotificationEnabled = true;

    /**
     * 이메일 알림 수신 동의 여부 — 기본값 {@code true}. 사용자가 그 순간 직접 요청해서 발급되는
     * 트랜잭션성 메일(회원가입/계정 동결 해제/비밀번호 재설정 공용 인증코드 {@code EmailType.AUTH})은
     * 이 값과 무관하게 항상 발송된다 — 꺼져 있으면 계정 복구 수단 자체가 막혀버리기 때문이다.
     * 반대로 관리자·시스템이 능동적으로 보내는 정보성 안내 메일
     * (창작자 가입 반려 안내 {@code EmailType.MEMBER_STATUS_REJECT})은 이 값이 {@code true}인
     * 회원에게만 보낸다 — {@code InquiryService.handleReject()}가 메일 발송 이벤트를 발행하는
     * 시점에 이 값을 함께 실어 보내고, {@code RabbitMqManager}가 그 플래그를 보고 실제 발송 여부를
     * 판단한다. 신고 처리 결과 메일은 task.md 1번에 따라 제거했다({@code ReportService.process()}).
     */
    private Boolean emailNotificationEnabled = true;

    /**
     * 이벤트·혜택 푸시 수신 동의 여부 — 기본값 {@code true}. task.md 1번 — 060번 changeset이 미룬
     * 세 번째 알림 토글을 다른 두 토글({@link #orderNotificationEnabled}, {@link #emailNotificationEnabled})과
     * 동일한 방식(서버 저장, {@code MemberUpdateRequest}로 개별 변경)으로 신설한다. 발송 경로 자체가
     * 아직 없어(이벤트/혜택을 FCM으로 보내는 곳이 없음) 이 값은 저장·조회만 되고 어디서도 읽지 않는다
     * — 발송 기능이 생기면 그때 {@code FcmService}가 이 값을 확인하도록 연결해야 한다.
     */
    private Boolean eventBenefitPushEnabled = true;

    /**
     * 마지막으로 동결(FROZEN)된 사유와 시각 — 관리자·CS 확인용 기록이다. 동결이 해제돼도 지우지 않고 다음
     * 동결 때 덮어쓴다. 사용자 응답 문구에는 쓰지 않는다.
     */
    @Enumerated(EnumType.STRING)
    private FreezeReason lastFrozenReason;
    private LocalDateTime lastFrozenAt;

    @OneToMany(mappedBy = "member", cascade = CascadeType.ALL, orphanRemoval = true)
    @BatchSize(size = 100)
    private List<GenreAssociation> genreAssociations = new ArrayList<>();

    @Builder
    public Member(Integer day, Integer month, Integer year, MemberType memberType, LoginType loginType, Gender gender,
                  String password, String profileUrl, String email, String nickName,
                  LocalDateTime lastLoginAt, String providerId, EmailWhiteList emailWhiteList, MemberStatus memberStatus) {
        this.day = day;
        this.month = month;
        this.password = password;
        this.year = year;
        this.memberType = memberType;
        this.loginType = loginType;
        this.gender = gender;
        this.profileUrl = profileUrl;
        this.email = email;
        this.nickName = nickName;
        this.lastLoginAt = lastLoginAt;
        this.providerId = providerId;
        this.emailWhiteList = emailWhiteList;
        this.memberStatus = memberStatus;
        // 임시 조치(task.md, "KG이니시스 API 임시 비활성화" 항목) — creator 회원만 businessAuthCompleted
        // 기본값을 true로 세팅한다. AUDIENCE/MASTER는 이 플래그를 쓰지 않으므로 필드 기본값(false) 그대로
        // 둔다. 위 businessAuthCompleted 필드 javadoc 참고.
        if (memberType == MemberType.CREATOR) {
            this.businessAuthCompleted = true;
        }
    }

    /**
     * year/month/day를 조합한 생년월일 — 셋 중 하나라도 없으면(본인인증 전 등) null.
     * {@code Order.resolveBuyerBirthDate()}/{@code TicketOrderTransactionService}가 예매자 정보
     * 미입력 시 이 값으로 대체하는 데 쓴다.
     */
    @JsonIgnore
    public LocalDate getBirthDate() {
        if (year == null || month == null || day == null) return null;
        return LocalDate.of(year, month, day);
    }

    /**
     * 탈퇴 여부 — 별도 soft-delete 컬럼 대신 {@link MemberStatus#DELETED} 상태로 표현한다.
     * memberStatus로부터 계산되는 파생 값이라 실제 필드/setter가 없다 — Jackson이 "deleted"로 직렬화는 하지만
     * 역직렬화할 대응 필드가 없어 Redis 캐시(Member JSON round-trip)에서 UnrecognizedPropertyException을
     * 유발하므로 JSON 직렬화 대상에서 제외한다.
     */
    @JsonIgnore
    public boolean isDeleted() {
        return this.memberStatus == MemberStatus.DELETED;
    }

    /** 동결 여부 — {@link #isDeleted}와 같은 이유로 JSON 직렬화 대상에서 제외한다. */
    @JsonIgnore
    public boolean isFrozen() {
        return this.memberStatus == MemberStatus.FROZEN;
    }

    /** 주문 관련 알림을 받는지 — 값이 비어 있으면 끈 것으로 본다. {@link #isDeleted}와 같은 이유로 JSON 직렬화 대상에서 제외한다. */
    @JsonIgnore
    public boolean acceptsOrderNotification() {
        return Boolean.TRUE.equals(this.orderNotificationEnabled);
    }

    /**
     * 소셜 로그인으로 이 계정에 들어올 수 있는지 — 이메일/비밀번호 가입 계정과 다른 제공자로 가입한 계정은
     * 거부한다(이메일이 같다는 것만으로는 같은 사람이라고 볼 수 없다). 탈퇴(DELETED) 회원은
     * MQ 후처리가 row를 하드 삭제하기 전 잠깐 남아 있는 상태라 삭제가 끝나 같은 provider 계정으로 다시
     * 가입할 수 있을 때까지 거부한다. 동결 계정은 해제 메일 발송이라는 부수효과가 필요해 호출부가
     * {@link #isFrozen}으로 따로 처리한다.
     */
    public void assertSocialLoginAllowed(LoginType provider) {
        if (this.loginType == LoginType.LOCAL) {
            throw new NonMemberException("oauth2가 지원되지 않는 회원입니다");
        }
        if (this.loginType != provider) {
            throw new NonMemberException("다른 소셜 로그인으로 가입된 이메일입니다");
        }
        if (isDeleted()) {
            throw new NonMemberException("탈퇴 처리 중인 계정입니다. 잠시 후 다시 시도해주세요");
        }
    }

    /** 소셜 로그인 계정은 이메일이 OAuth 제공자 소유라 변경할 수 없다. */
    public void assertEmailChangeable() {
        if (this.loginType != LoginType.LOCAL) {
            throw new IllegalArgumentException("소셜 로그인 계정은 이메일을 변경할 수 없습니다");
        }
    }

    public void assertPasswordChangeable() {
        if (this.loginType != LoginType.LOCAL) {
            throw new IllegalArgumentException("소셜 로그인 계정은 비밀번호를 변경할 수 없습니다");
        }
    }

    /**
     * 비밀번호 재설정 가능 여부 — 인증 완료 플래그를 받은 뒤 동결된 경우도 막는다. 동결 계정은 동결
     * 해제(/mail/unFrozen)만 가능하다.
     */
    public void assertPasswordResettable() {
        if (isDeleted() || this.loginType != LoginType.LOCAL) {
            throw new IllegalArgumentException("비밀번호 재설정이 불가능한 계정입니다");
        }
        if (isFrozen()) {
            throw new AccessForbiddenException("동결된 계정은 동결을 먼저 해제해야 비밀번호를 재설정할 수 있습니다");
        }
    }

    public void assertUnfreezable() {
        if (!isFrozen()) {
            throw new IllegalArgumentException("정지(FROZEN) 상태의 계정만 해제할 수 있습니다");
        }
    }

    /**
     * 본인인증에서 검증된 실명 — 계좌 소유주명으로 그대로 쓴다. 없다는 것은 본인인증 미완료를 의미한다.
     * getter 이름을 피한 것은 Redis 캐시(Member JSON round-trip)에 파생 속성이 섞이지 않게 하기 위해서다.
     */
    public String verifiedName() {
        if (this.name == null) {
            throw new IllegalArgumentException("계좌 인증 전에 본인인증을 먼저 완료해야 합니다.");
        }
        return this.name;
    }

    /** 본인인증이 채워둔 생년월일을 yyyyMMdd로 — 계좌 인증은 이 값을 전제로 하므로 없으면 진행할 수 없다. */
    public String verifiedBirthDateYyyyMmDd() {
        if (this.year == null || this.month == null || this.day == null) {
            throw new IllegalArgumentException("계좌 인증 전에 본인인증을 먼저 완료해야 합니다.");
        }
        return String.format("%04d%02d%02d", this.year, this.month, this.day);
    }

    /**
     * 관객이 본인인증 없이 이름/휴대폰을 직접 입력 — 창작자는 사업자 인증 흐름의 실명을 써야 해서 막는다.
     * 이름은 앞뒤 공백을 지우고, 비어 있으면 거부한다. null인 인자는 기존 값을 유지한다.
     */
    public void changeContactInfo(String name, String phoneNumber) {
        if (this.memberType != MemberType.AUDIENCE) {
            throw new IllegalArgumentException("이름/휴대폰 번호 직접 입력은 관객만 가능합니다.");
        }
        String trimmed = name != null ? name.trim() : null;
        if (trimmed != null && trimmed.isEmpty()) {
            throw new IllegalArgumentException("이름은 비워둘 수 없습니다.");
        }
        updateContactInfo(trimmed, phoneNumber);
    }

    // 관심 장르 연결은 이력 가치가 없는 단순 조인 데이터이므로, 기존 updateGenreAndRegion()와
    // 동일하게 cascade=ALL+orphanRemoval을 이용해 실제로 제거한다.
    public void clearGenreAssociations() {
        this.genreAssociations.clear();
    }

    public void update(String nickName, Gender gender, Integer year, Integer month, Integer day) {
        this.nickName = nickName;
        if (gender != null) this.gender = gender;
        if (year != null) this.year = year;
        if (month != null) this.month = month;
        if (day != null) this.day = day;
    }

    public void updateProfileUrl(String profileUrl) {
        this.profileUrl = profileUrl;
    }

    /**
     * 계정 이메일 변경 — {@code MemberService#changeEmail}이 호출 전에 이미
     * loginType==LOCAL 확인, 중복 이메일 확인, 새 이메일 인증 완료 확인(Redis)을 모두 마친
     * 뒤에만 호출한다. JWT는 email이 아니라 memberId(id claim)를 subject로 쓰므로
     * ({@code JwtUtility.makeToken}) 이메일 변경이 기존 로그인 세션을 무효화하지 않는다.
     */
    public void updateEmail(String email) {
        this.email = email;
    }

    public void updateLastLoginAt() {
        this.lastLoginAt = LocalDateTime.now();
    }

    public void updateMemberStatus(MemberStatus memberStatus) {
        this.memberStatus = memberStatus;
    }

    /** FREEZE 전이가 성공한 직후 호출해 동결 사유와 시각을 남긴다. */
    public void recordFreeze(FreezeReason reason) {
        this.lastFrozenReason = reason;
        this.lastFrozenAt = LocalDateTime.now();
    }

    public void updateGenreAndRegion(List<GenreEntity> genres, Region region) {
        if (region != null) this.region = region;
        if (genres != null) {
            if (genres.size() > MAX_GENRE_COUNT) {
                throw new IllegalArgumentException("관심 장르는 최대 " + MAX_GENRE_COUNT + "개까지 선택할 수 있습니다.");
            }
            this.genreAssociations.clear();
            genres.forEach(g -> this.genreAssociations.add(GenreAssociation.forMember(this, g)));
        }
    }

    public void updatePassword(String encodedPassword) {
        this.password = encodedPassword;
    }

    /**
     * provider refresh_token 조건부 갱신 — {@code null}/blank는 절대 덮어쓰지 않는다.
     * 구글처럼 재동의 없는 재로그인에서 provider가 refresh_token을 다시 내려주지 않는 경우, 응답에
     * 값이 없다고 기존 저장값을 지워버리면 탈퇴 시 unlink에 쓸 토큰이 통째로 사라지기 때문이다.
     */
    public void updateProviderRefreshToken(String refreshToken) {
        if (refreshToken != null && !refreshToken.isBlank()) {
            this.providerRefreshToken = refreshToken;
        }
    }

    public void updateVerificationInfo(String phoneNumber, String name, Integer year, Integer month, Integer day,
                                        Gender gender, String ciHash) {
        this.phoneNumber = phoneNumber;
        this.name = name;
        this.year = year;
        this.month = month;
        this.day = day;
        this.gender = gender;
        this.ciHash = ciHash;
        completeAuthCheck();
    }

    /**
     * 본인인증 없이 관객이 직접 입력한 이름/휴대폰 반영 — null인 인자는 유지한다. 이 값은 검증되지
     * 않았으며 {@code authCheck}는 건드리지 않는다. 이후 본인인증이 완료되면
     * {@link #updateVerificationInfo}가 이 값을 그대로 덮어쓴다.
     */
    public void updateContactInfo(String name, String phoneNumber) {
        if (name != null) this.name = name;
        if (phoneNumber != null) this.phoneNumber = phoneNumber;
    }

    /**
     * 본인인증(개인) 또는 사업자 인증(creator) 완료 표시 — {@link com.yeogong.demo.security.filter.JwtAuthFilter}가
     * 이 플래그로 인증 게이트를 판단한다.
     */
    public void completeAuthCheck() {
        this.authCheck = true;
        this.authCheckAt = LocalDateTime.now();
    }

    /** creator 계좌/파트너 인증 신규 제출 완료 표시 — {@code BusinessAuthService#submit}이 성공 시 호출한다. */
    public void completeBusinessAuth() {
        this.businessAuthCompleted = true;
    }

    /** 주문 관련 알림 수신 동의 여부 변경 — {@code MemberService#updateMember}가 {@code MemberUpdateRequest}로부터 위임한다. */
    public void updateOrderNotificationEnabled(boolean orderNotificationEnabled) {
        this.orderNotificationEnabled = orderNotificationEnabled;
    }

    /** 이메일 알림 수신 동의 여부 변경 — {@code MemberService#updateMember}가 {@code MemberUpdateRequest}로부터 위임한다. */
    public void updateEmailNotificationEnabled(boolean emailNotificationEnabled) {
        this.emailNotificationEnabled = emailNotificationEnabled;
    }

    /** 이벤트·혜택 푸시 수신 동의 여부 변경 — {@code MemberService#updateMember}가 {@code MemberUpdateRequest}로부터 위임한다. */
    public void updateEventBenefitPushEnabled(boolean eventBenefitPushEnabled) {
        this.eventBenefitPushEnabled = eventBenefitPushEnabled;
    }

    /**
     * 계좌 인증 완료 플래그를 되돌린다 — {@code IdentityVerificationService#verifyIdentity}가 본인인증 재시도로 실명이
     * 바뀐 것을 감지했을 때 호출한다. 예금주명이 항상 {@code name}을 그대로 쓰는 구조라, 실명이 바뀌면
     * 기존에 등록된 계좌 인증(BusinessAuth)의 예금주명이 낡은 값이 되므로 재제출이 필요하다는 신호다.
     *
     * <p><b>임시 조치("KG이니시스 API 임시 비활성화"):</b> 지금은 실제로 되돌리지 않고
     * no-op이다 — {@code BusinessAuthController}의 재제출/재인증 절차 자체가 막혀 있어, 여기서 되돌리면
     * 그 창작자는 businessAuthCompleted를 다시 {@code true}로 만들 방법이 없어져 공연 등록
     * ({@code @RequireBusinessAuth})이 영구히 막힌다. KG이니시스 API가 다시 열리면 이 메서드 본문을
     * {@code this.businessAuthCompleted = false;}로 되돌려야 한다.</p>
     */
    public void resetBusinessAuthCompleted() {
        // 임시 조치 기간 동안은 아무 것도 하지 않는다 — 위 javadoc 참고.
    }
}
