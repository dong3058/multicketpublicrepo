package com.yeogong.demo.alarm.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "알림 읽음 여부")
public record AlarmReadStatusResponse(
        @Schema(description = "알림 id", example = "120", requiredMode = Schema.RequiredMode.REQUIRED)
        Long alarmId,
        @Schema(description = "읽음 여부 — true면 이미 읽은 알림이라 푸시를 띄우지 않는다", example = "false",
                requiredMode = Schema.RequiredMode.REQUIRED)
        boolean read
) {
}
