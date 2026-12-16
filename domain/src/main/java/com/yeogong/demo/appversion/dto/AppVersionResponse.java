package com.yeogong.demo.appversion.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.yeogong.demo.appversion.AppPlatform;
import com.yeogong.demo.appversion.AppVersion;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.time.LocalDate;
import java.time.LocalDateTime;

@Getter
@Schema(description = "앱 버전 응답")
public class AppVersionResponse {

    @Schema(description = "ID", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Long id;
    @Schema(description = "대상 플랫폼")
    private final AppPlatform platform;
    @Schema(description = "버전 (semver, MAJOR.MINOR.PATCH)", example = "1.2.3")
    private final String version;
    @Schema(description = "적용일자")
    private final LocalDate appliedDate;
    @Schema(description = "업데이트 내역")
    private final String updateNote;
    @Schema(description = "등록일시")
    private final LocalDateTime createDate;

    private AppVersionResponse(Long id, AppPlatform platform, String version, LocalDate appliedDate,
                                String updateNote, LocalDateTime createDate) {
        this.id = id;
        this.platform = platform;
        this.version = version;
        this.appliedDate = appliedDate;
        this.updateNote = updateNote;
        this.createDate = createDate;
    }

    public static AppVersionResponse from(AppVersion appVersion) {
        return new AppVersionResponse(appVersion.getId(), appVersion.getPlatform(), appVersion.getVersionString(),
                appVersion.getAppliedDate(), appVersion.getUpdateNote(), appVersion.getCreateDate());
    }

    // NoticeResponse에 중첩된 채로 NoticeRedisService의 캐시(JSON 문자열)에 함께 직렬화되므로,
    // NoticeResponse.of와 동일한 이유로 역직렬화 생성 경로가 필요하다.
    @JsonCreator
    public static AppVersionResponse of(
            @JsonProperty("id") Long id,
            @JsonProperty("platform") AppPlatform platform,
            @JsonProperty("version") String version,
            @JsonProperty("appliedDate") LocalDate appliedDate,
            @JsonProperty("updateNote") String updateNote,
            @JsonProperty("createDate") LocalDateTime createDate) {
        return new AppVersionResponse(id, platform, version, appliedDate, updateNote, createDate);
    }
}
