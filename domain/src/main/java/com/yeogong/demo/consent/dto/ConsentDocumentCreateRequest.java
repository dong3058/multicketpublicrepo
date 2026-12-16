package com.yeogong.demo.consent.dto;

import com.yeogong.demo.consent.ConsentType;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;

// task.md 추가 지시(2차) 2번 — 등록과 수정을 하나의 프로세스로 합치면서 버전 입력 필드 자체를
// 없앴다. 서버가 등록 시점에 같은 타입의 직전 버전 + 0.1(최초 등록은 1.0)로 자동 계산한다
// (ConsentDocumentService.register() 참고).
@Getter
@Schema(description = "약관 본문 등록 요청. 같은 타입에 이미 현재 버전이 있으면 그 버전을 폐기하고 " +
        "새 버전으로 교체합니다(수정 전용 API는 없습니다).")
public class ConsentDocumentCreateRequest {

    @NotNull
    @Schema(description = "약관 타입", example = "SERVICE_TERMS")
    private ConsentType type;

    @NotBlank
    @Schema(description = "약관 본문 내용")
    private String content;
}
