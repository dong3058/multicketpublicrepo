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

@Getter
public class NoticeCreateRequest {

    @NotNull
    @Schema(description = "공고 타입", example = "CANCEL_REFUND_FREE")
    private NoticeType type;

    // task.md 4번 — 제목은 모든 타입 공통으로 필수값이다.
    @NotBlank
    @Schema(description = "공고 제목")
    private String title;

    @NotBlank
    @Schema(description = "공고 내용")
    private String content;

    // task.md(공지 관련 추가 지시 4번) — 모든 타입 공통 필수. MAINTENANCE 타입에서는 점검 종료 시각을 겸한다.
    @NotNull
    @Schema(description = "만료 시각 (모든 타입 공통 필수. MAINTENANCE 타입에서는 점검 종료 시각을 겸함)")
    private LocalDateTime expireDate;

    // task.md 2번 — APP_UPDATE 타입일 때만 값을 채울 수 있다(그 외 타입은 반드시 비워야 함). 검증은
    // NoticeService.validateTypeSpecificFields 참고.
    @Schema(description = "업데이트 강제/권장 여부 (APP_UPDATE 타입만 필수, 그 외 타입은 비워둠)")
    private NoticeUpdatePolicy updatePolicy;

    // task.md 3·5번 — APP_UPDATE/URGENT/MAINTENANCE 타입일 때만 필수(비어있으면 안 됨), 그 외 타입은
    // 비워야 한다. APP_UPDATE는 IOS/ANDROID만 허용(ALL 불가), URGENT/MAINTENANCE는 IOS/ANDROID/ALL
    // 모두 허용. 값은 DeviceTypeResolver가 요청 판별에 쓰는 것과 같은 DeviceType을 그대로 쓴다
    // (task.md 추가 지시 2번 — 별도 enum을 만들지 않음).
    @Schema(description = "업데이트/점검 대상 플랫폼 (APP_UPDATE/URGENT/MAINTENANCE 타입만 필수, 그 외 타입은 비워둠)")
    private List<DeviceType> targetPlatforms;

    // task.md(공지 관련 추가 지시 5번) — MAINTENANCE 타입일 때만 필수(생성과 동시에 점검 시간표가
    // 확정된다), 그 외 타입은 비워야 한다. 종료 시각은 별도 필드 없이 위 expireDate를 재사용한다
    // (예전 Maintenance 엔티티의 startDate/endDate가 이 두 필드로 통합됨).
    @Schema(description = "점검 시작 일시 (MAINTENANCE 타입만 필수)")
    private LocalDateTime maintenanceStartDate;

    // task.md(공지 관련 추가 지시 4번) — 모든 타입 공통 필수(NoticeUpdateRequest와 동일하게 맞춤 —
    // 마이그레이션 누락으로 한동안 이 필드에 @NotNull이 빠져 있었다).
    @NotNull
    @Schema(description = "공지 대상자 Audience 레벨이면 모든 사람이 대상자이다.")
    private MemberType memberType;

    // task.md(공지 관련 추가 지시) 1·6번 — 모든 타입 공통 필수. "이 공지를 보려면 앱이 최소 이
    // 버전 이상이어야 한다"는 의미. 관리자는 GET /admin/app-version(이력 조회, 최신순)에서 골라서
    // 넘긴다.
    @NotNull
    @Schema(description = "연결할 앱 버전 ID (앱의 최소 요구사항). GET /admin/app-version 이력 조회 결과 중 선택")
    private Long appVersionId;
}
