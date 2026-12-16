package com.yeogong.demo.notice.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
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

// 공개(비관리자) API 응답 — 작성자 id/email처럼 관리자 전용 정보는 담지 않는다. 관리자 화면용
// 응답은 NoticeListDto/NoticeDetailResponse를 따로 쓴다.
@Getter
public class NoticeResponse {

    @Schema(description = "공고 ID", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Long id;

    @Schema(description = "공고 타입")
    private final NoticeType type;

    @Schema(description = "공고 제목")
    private final String title;

    @Schema(description = "공고 내용")
    private final String content;

    @Schema(description = "등록 일시")
    private final LocalDateTime createDate;

    @Schema(description = "만료 시각 (모든 타입 공통. MAINTENANCE 타입에서는 점검 종료 시각을 겸함)")
    private final LocalDateTime expireDate;

    @Schema(description = "점검 시작 일시 (MAINTENANCE 타입만 값이 있음)")
    private final LocalDateTime maintenanceStartDate;

    @Schema(description = "업데이트 강제/권장 여부 (APP_UPDATE 타입만 값이 있음)")
    private final NoticeUpdatePolicy updatePolicy;

    @Schema(description = "업데이트/점검 대상 플랫폼 (APP_UPDATE/URGENT/MAINTENANCE 타입만 값이 있음)")
    private final List<DeviceType> targetPlatforms;

    @Schema(description = "적용 대상자 Audience는 전부다 적용.")
    private final MemberType memberType;

    // task.md(공지 관련 추가 지시) 1·2·6번 — 모든 타입 공통으로 항상 채워지는 연결된 앱 버전
    // ("이 공지를 보려면 앱이 최소 이 버전 이상이어야 한다"는 의미).
    @Schema(description = "연결된 앱 버전 (앱의 최소 요구사항)")
    private final AppVersionResponse appVersion;

    private NoticeResponse(Long id, NoticeType type, String title, String content, LocalDateTime createDate,
                           LocalDateTime expireDate, LocalDateTime maintenanceStartDate,
                           NoticeUpdatePolicy updatePolicy, List<DeviceType> targetPlatforms, MemberType memberType,
                           AppVersionResponse appVersion) {
        this.id = id;
        this.type = type;
        this.title = title;
        this.content = content;
        this.createDate = createDate;
        this.expireDate = expireDate;
        this.maintenanceStartDate = maintenanceStartDate;
        this.updatePolicy = updatePolicy;
        this.targetPlatforms = targetPlatforms;
        this.memberType=memberType;
        this.appVersion = appVersion;
    }


    public static NoticeResponse from(Notice notice) {
        return new NoticeResponse(
                notice.getId(),
                notice.getType(),
                notice.getTitle(),
                notice.getContent(),
                notice.getCreateDate(),
                notice.getExpireDate(),
                notice.getMaintenanceStartDate(),
                notice.getUpdatePolicy(),
                notice.getTargetPlatforms(),
                notice.getMemberType(),
                AppVersionResponse.from(notice.getAppVersion())
        );
    }

    // task.md 3번 — CANCEL_REFUND_PAID(유료 공연 취소/환불 규정) 공고는 관리자가 쓴 안내문 뒤에
    // 코드 상수(RefundPolicy)로 생성한 환불 비율 표를 항상 덧붙여 반환한다(NoticeService 참고).
    // 관리자가 이 표를 직접 수기로 입력하다 실제 계산 로직과 어긋나던 문제를 막기 위함 — DB의
    // content 자체는 건드리지 않고 응답을 조립하는 시점에만 덧붙인다.
    public static NoticeResponse withAppendedContent(Notice notice, String appendedContent) {
        NoticeResponse base = from(notice);
        return new NoticeResponse(
                base.id, base.type, base.title, base.content + "\n\n" + appendedContent,
                base.createDate, base.expireDate, base.maintenanceStartDate, base.updatePolicy,
                base.targetPlatforms, base.memberType, base.appVersion);
    }

    // NoticeRedisService가 캐시(JSON 문자열)를 다시 객체로 되돌릴 때 쓰는 생성 경로. 필드가 전부 final이고
    // 생성자가 private이라 Jackson 기본 역직렬화(무인자 생성자 + setter)가 불가능해 명시적으로 열어준다.
    @JsonCreator
    public static NoticeResponse of(
            @JsonProperty("id") Long id,
            @JsonProperty("type") NoticeType type,
            @JsonProperty("title") String title,
            @JsonProperty("content") String content,
            @JsonProperty("createDate") LocalDateTime createDate,
            @JsonProperty("expireDate") LocalDateTime expireDate,
            @JsonProperty("maintenanceStartDate") LocalDateTime maintenanceStartDate,
            @JsonProperty("updatePolicy") NoticeUpdatePolicy updatePolicy,
            @JsonProperty("targetPlatforms") List<DeviceType> targetPlatforms,
            @JsonProperty("memberType") MemberType memberType,
            @JsonProperty("appVersion") AppVersionResponse appVersion) {
        return new NoticeResponse(id, type, title, content, createDate, expireDate,
                maintenanceStartDate, updatePolicy, targetPlatforms, memberType, appVersion);
    }
}
