package com.yeogong.demo.notice.dto;

import com.yeogong.demo.member.domain.MemberFallback;
import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.appversion.dto.AppVersionResponse;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.notice.Notice;
import com.yeogong.demo.notice.NoticeType;
import com.yeogong.demo.notice.NoticeUpdatePolicy;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

// task.md 4번 — 관리자 공고 상세 조회 응답. 작성자 id/email을 포함한다.
@Getter
@Schema(description = "공고 상세 조회 응답 (관리자)")
public class NoticeDetailResponse {

    @Schema(description = "공고 ID", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Long id;
    @Schema(description = "공고 타입")
    private final NoticeType type;
    @Schema(description = "공고 제목")
    private final String title;
    @Schema(description = "공고 내용")
    private final String content;
    @Schema(description = "만료 시각 (모든 타입 공통. MAINTENANCE 타입에서는 점검 종료 시각을 겸함)")
    private final LocalDateTime expireDate;
    // task.md(공지 관련 추가 지시 5번) — MAINTENANCE 타입에만 값이 있다(예전 Maintenance 엔티티가
    // Notice에 통합됨). 그 외 타입은 항상 null.
    @Schema(description = "점검 시작 일시 (MAINTENANCE 타입만 값이 있음)")
    private final LocalDateTime maintenanceStartDate;
    @Schema(description = "업데이트 강제/권장 여부")
    private final NoticeUpdatePolicy updatePolicy;
    @Schema(description = "업데이트/점검 대상 플랫폼")
    private final List<DeviceType> targetPlatforms;
    @Schema(description = "작성자(관리자) ID. 마이그레이션 이전 공고는 null")
    private final Long writerId;
    @Schema(description = "작성자(관리자) 이메일. 마이그레이션 이전 공고는 null, 탈퇴로 회원 정보가 삭제된 경우 null")
    private final String writerEmail;
    @Schema(description = "등록일시")
    private final LocalDateTime createDate;
    @Schema(description = "수정일시")
    private final LocalDateTime updateDate;
    @Schema(description = "적용 대상자 AUDIENCE의 경우 전부 적용됨.")
    private final MemberType memberType;
    @Schema(description = "연결된 앱 버전 (앱의 최소 요구사항)")
    private final AppVersionResponse appVersion;

    private NoticeDetailResponse(Notice notice) {
        this.id = notice.getId();
        this.type = notice.getType();
        this.title = notice.getTitle();
        this.content = notice.getContent();
        this.expireDate = notice.getExpireDate();
        this.maintenanceStartDate = notice.getMaintenanceStartDate();
        this.updatePolicy = notice.getUpdatePolicy();
        this.targetPlatforms = notice.getTargetPlatforms();
        // Member를 즉시 조회해 매핑 — 이메일을 스냅샷하지 않으므로 회원이 이메일을 바꾸면 과거
        // 공고 목록에도 최신 이메일이 그대로 보인다(정산 스냅샷과 달리 보존할 법적 필요가 없다).
        this.writerId = notice.getWriter() != null ? notice.getWriter().getId() : null;
        this.writerEmail = MemberFallback.email(notice.getWriter());
        this.createDate = notice.getCreateDate();
        this.updateDate = notice.getUpdateDate();
        this.memberType=notice.getMemberType();
        this.appVersion = AppVersionResponse.from(notice.getAppVersion());
    }

    public static NoticeDetailResponse from(Notice notice) {
        return new NoticeDetailResponse(notice);
    }
}
