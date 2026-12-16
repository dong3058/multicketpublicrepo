package com.yeogong.demo.consent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;

// task.md 추가 지시 3번 — 동의 본문(ConsentDocument)이 별도 엔티티로 분리되면서, 클라이언트는
// "어떤 타입에 동의하는지"가 아니라 "어떤 문서(documentId)에 동의하는지"를 지정한다. type은
// 그 documentId가 가리키는 문서로부터 서버가 그대로 파생시킨다(GET /consent-document로 미리
// 조회한 현재 문서의 id를 그대로 넘기면 된다).
@Getter
@NoArgsConstructor
@Schema(description = "약관 동의 항목 하나")
public class ConsentItemRequest {

    @NotNull
    @Schema(description = "동의 대상 약관 문서 ID (GET /consent-document 응답의 id)", example = "1")
    private Long documentId;

    @NotNull
    @Schema(description = "동의 여부", example = "true")
    private Boolean agreed;
}
