package com.yeogong.demo.notice;

import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.appversion.AppVersion;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Getter
@NoArgsConstructor
public class Notice extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    // 관리자 화면에서 필수로 노출/입력하는 제목. 기존 공고 타입(취소환불규정 등)은 제목 없이
    // content만으로 운영돼 왔던 데이터라 DB 컬럼은 마이그레이션에서 기본값을 채워 넣지만, 신규
    // 생성/수정 요청에서는 NoticeCreateRequest/NoticeUpdateRequest가 항상 필수값으로 요구한다.
    @Column(nullable = false)
    private String title;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private NoticeType type;

    @Column(columnDefinition = "TEXT", nullable = false)
    private String content;

    // 모든 타입 공통 필수. 폴링 조회(APP_UPDATE/URGENT/MAINTENANCE)의 "만료 안 지난 것만" 필터로도
    // 쓰이고, MAINTENANCE 타입에서는 점검 종료 시각(=maintenanceStartDate와 짝을 이루는 종료
    // 경계)을 겸한다 — 별도 종료 필드를 두지 않고 재사용한다.
    @Column(nullable = false)
    private LocalDateTime expireDate;

    // MAINTENANCE 타입에서만 값을 가지는 점검 시작 시각. 예전 Maintenance 엔티티의 startDate가
    // 여기로 통합됐다(종료는 expireDate 재사용). 그 외 타입은 항상 null.
    private LocalDateTime maintenanceStartDate;

    // 공고를 등록한 관리자. 이전엔 이 값이 없어 잘못된 공고를 발견해도 누구에게 확인해야 하는지
    // 알 수 없었다. 기존(마이그레이션 이전) 공고는 작성자를 알 수 없어 null이 허용된다. 신규 생성
    // 시에는 NoticeService.saveNotice가 항상 로그인한 관리자로 채운다.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "writer_id", foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    private Member writer;

    // APP_UPDATE 타입에서만 값을 가지며, 그 외 타입은 항상 null이다.
    @Enumerated(EnumType.STRING)
    private NoticeUpdatePolicy updatePolicy;

    // 모든 타입 공통 필수. 기존(마이그레이션 이전) 공고는 전부 일반 사용자 대상으로 운영돼 왔으므로
    // AUDIENCE로 백필한다(072번 마이그레이션 참고).
    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private MemberType memberType;

    // 공고와 앱 버전의 다:1(N:1) 관계. 타입과 무관하게 모든 공고가 필수로 하나의 AppVersion을
    // 참조한다. "이 공지를 보려면 앱이 최소 이 버전 이상이어야 한다"는 의미로 해석한다(실제
    // 강제/권장 업데이트 여부는 여전히 NoticeType.APP_UPDATE + NoticeUpdatePolicy가 결정하고,
    // 이 필드는 모든 타입에 공통으로 붙는 참조 메타데이터다). 관리자가 등록/수정 시 고를 수 있는
    // 후보 목록은 GET /admin/app-version(최신순)으로 조회한다.
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "app_version_id", nullable = false)
    private AppVersion appVersion;

    // APP_UPDATE/URGENT/MAINTENANCE 타입에서만 값을 가지며(필수, 비어있으면 안 됨), 그 외 타입은
    // 항상 빈 리스트다. 허용되는 조합(APP_UPDATE는 ALL 불가 등)은 NoticeService에서 검증한다.
    // 값은 DeviceTypeResolver가 요청을 판별할 때 쓰는 것과 같은 DeviceType(IOS/ANDROID/WEB)에
    // ALL을 더한 것 — 별도 enum(NoticeTargetPlatform)을 두지 않고 그대로 재사용한다.
    @ElementCollection
    @CollectionTable(name = "notice_target_platform", joinColumns = @JoinColumn(name = "notice_id"))
    @Column(name = "platform", nullable = false)
    @Enumerated(EnumType.STRING)
    private List<DeviceType> targetPlatforms = new ArrayList<>();

    public Notice(Member writer, NoticeType type, String title, String content, LocalDateTime expireDate,
                  LocalDateTime maintenanceStartDate, NoticeUpdatePolicy updatePolicy
            , List<DeviceType> targetPlatforms, MemberType memberType, AppVersion appVersion) {
        this.writer = writer;
        this.type = type;
        this.title = title;
        this.content = content;
        this.expireDate = expireDate;
        this.maintenanceStartDate = maintenanceStartDate;
        this.updatePolicy = updatePolicy;
        this.targetPlatforms = targetPlatforms != null ? new ArrayList<>(targetPlatforms) : new ArrayList<>();
        this.memberType=memberType;
        this.appVersion = appVersion;
    }

    // 관리자 공고 수정. 기존 행을 그대로 변경한다(append-only가 아님).
    public void update(NoticeType type, String title, String content, LocalDateTime expireDate,
                        LocalDateTime maintenanceStartDate,
                       NoticeUpdatePolicy updatePolicy, List<DeviceType> targetPlatforms, MemberType memberType,
                        AppVersion appVersion) {
        this.type = type;
        this.title = title;
        this.content = content;
        this.expireDate = expireDate;
        this.maintenanceStartDate = maintenanceStartDate;
        this.updatePolicy = updatePolicy;
        this.targetPlatforms.clear();
        if (targetPlatforms != null) {
            this.targetPlatforms.addAll(targetPlatforms);
        }
        this.memberType=memberType;
        this.appVersion = appVersion;
    }
}
