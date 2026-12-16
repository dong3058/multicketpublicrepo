package com.yeogong.demo.consent.dto;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.yeogong.demo.consent.ConsentDocument;
import com.yeogong.demo.consent.ConsentType;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.math.BigDecimal;

@Getter
@Schema(description = "약관 본문 응답")
public class ConsentDocumentResponse {

    @Schema(description = "약관 문서 ID", example = "1", requiredMode = Schema.RequiredMode.REQUIRED)
    private final Long id;

    @Schema(description = "약관 타입", example = "SERVICE_TERMS")
    private final ConsentType type;

    @Schema(description = "약관 본문 내용")
    private final String content;

    @Schema(description = "약관 버전 (같은 타입에서 등록될 때마다 직전 버전 + 0.1로 서버가 자동 계산)", example = "1.2")
    private final BigDecimal version;

    @Schema(description = "폐기 여부 (true면 더 이상 현재 버전이 아님)", example = "false")
    private final boolean deleted;

    // ConsentDocumentRedisService가 캐시(JSON 문자열)를 다시 객체로 되돌릴 때 이 생성자를 쓴다.
    // 필드가 전부 final이라 Jackson 기본 역직렬화(무인자 생성자 + setter)가 불가능해 명시적으로 열어준다.
    @JsonCreator
    public ConsentDocumentResponse(
            @JsonProperty("id") Long id,
            @JsonProperty("type") ConsentType type,
            @JsonProperty("content") String content,
            @JsonProperty("version") BigDecimal version,
            @JsonProperty("deleted") boolean deleted) {
        this.id = id;
        this.type = type;
        this.content = content;
        this.version = version;
        this.deleted = deleted;
    }

    public static ConsentDocumentResponse from(ConsentDocument document) {
        return new ConsentDocumentResponse(document.getId(), document.getType(), document.getContent(),
                document.getVersion(), document.isDeleted());
    }
}
