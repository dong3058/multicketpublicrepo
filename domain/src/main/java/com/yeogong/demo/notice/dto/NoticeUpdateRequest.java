package com.yeogong.demo.notice.dto;

import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.notice.NoticeType;
import com.yeogong.demo.notice.NoticeUpdatePolicy;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

// task.md 1번 — 관리자 공고 수정 요청. NoticeCreateRequest와 동일한 필드 구성이며, 기존 행을
// 전체 교체하듯 덮어쓴다(부분 수정 PATCH가 아니라 필드 전체를 다시 받는 방식). MAINTENANCE 타입
// 공고(점검)도 이 API로 수정한다 — 예전처럼 별도 /admin/maintenance/{id} 엔드포인트를 두지 않는다
// (task.md 추가 지시 5번 — Maintenance가 Notice에 통합됨).
@Getter
public class NoticeUpdateRequest {

    @NotNull
    @Schema(description = "공고 타입", example = "CANCEL_REFUND_FREE")
    private NoticeType type;

    @NotBlank
    @Schema(description = "공고 제목")
    private String title;

    @NotBlank
    @Schema(description = "공고 내용")
    private String content;

    @NotNull
    @Schema(description = "만료 시각 (모든 타입 공통 필수. MAINTENANCE 타입에서는 점검 종료 시각을 겸함)")
    private LocalDateTime expireDate;

    @Schema(description = "업데이트 강제/권장 여부 (APP_UPDATE 타입만 필수, 그 외 타입은 비워둠)")
    private NoticeUpdatePolicy updatePolicy;

    @Schema(description = "업데이트/점검 대상 플랫폼 (APP_UPDATE/URGENT/MAINTENANCE 타입만 필수, 그 외 타입은 비워둠)")
    private List<DeviceType> targetPlatforms;

    @Schema(description = "점검 시작 일시 (MAINTENANCE 타입만 필수)")
    private LocalDateTime maintenanceStartDate;

    @NotNull
    @Schema(description = "notice 적용 대상자 Audience 레벨이면 모든 사람이 대상자이다.")
    private MemberType memberType;

    // task.md(공지 관련 추가 지시) 1·6번 — 모든 타입 공통 필수. NoticeCreateRequest와 동일.
    @NotNull
    @Schema(description = "연결할 앱 버전 ID (앱의 최소 요구사항). GET /admin/app-version 이력 조회 결과 중 선택")
    private Long appVersionId;
}
