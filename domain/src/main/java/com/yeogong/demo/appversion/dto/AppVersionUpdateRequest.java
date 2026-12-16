package com.yeogong.demo.appversion.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

// task.md(공지 관련 추가 지시 1번) — updateNote(업데이트 내역)만 수정 가능. platform/version/
// appliedDate는 append-only 이력의 정체성이라 이 요청에 아예 필드를 두지 않는다.
@Getter
public class AppVersionUpdateRequest {

    @Schema(description = "업데이트 내역")
    private String updateNote;
}
