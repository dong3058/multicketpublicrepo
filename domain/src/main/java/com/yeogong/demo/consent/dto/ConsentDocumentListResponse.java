package com.yeogong.demo.consent.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;

import java.util.List;

@Getter
@Schema(description = "약관 본문 목록 조회 응답")
public class ConsentDocumentListResponse {

    @Schema(description = "약관 본문 목록", requiredMode = Schema.RequiredMode.REQUIRED)
    private final List<ConsentDocumentResponse> data;

    // task.md 추가 지시(2차) 1번 — 공개 "현재 문서" 목록(GET /consent-document)에는 페이지네이션
    // 개념이 없어(타입당 최대 1건, 항상 전체 반환) 이 값이 null이다. 관리자단 커서 목록
    // (GET /admin/consent-document)에서만 실제 값이 채워진다.
    @Schema(description = "다음 페이지 존재 여부 (관리자단 커서 목록에서만 값이 채워짐)", nullable = true)
    private final Boolean hasNext;

    public ConsentDocumentListResponse(List<ConsentDocumentResponse> data) {
        this(data, null);
    }

    public ConsentDocumentListResponse(List<ConsentDocumentResponse> data, Boolean hasNext) {
        this.data = data;
        this.hasNext = hasNext;
    }
}
