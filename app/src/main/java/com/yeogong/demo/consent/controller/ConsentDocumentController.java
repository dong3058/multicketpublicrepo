package com.yeogong.demo.consent.controller;

import com.yeogong.demo.consent.dto.ConsentDocumentListResponse;
import com.yeogong.demo.consent.service.ConsentDocumentService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "ConsentDocument", description = "약관 본문 조회 API")
@RestController
@RequiredArgsConstructor
@RequestMapping("/consent-document")
public class ConsentDocumentController {

    private final ConsentDocumentService consentDocumentService;

    @Operation(
            summary = "현재 약관 본문 목록 조회",
            description = """
                    온보딩/마이페이지에서 사용자에게 실제로 보여줄 약관 본문을 타입별로(SERVICE_TERMS/
                    PRIVACY_POLICY/AGE_OVER_14/MARKETING) 하나씩 반환합니다. 로그인 여부와 무관하게
                    호출할 수 있습니다 — 회원가입 전 온보딩 화면에서도 필요하기 때문입니다.

                    응답의 각 항목 id가 `POST /api/member/request/signUp`의 `consents[].documentId`
                    또는 `POST /api/member/consent`에 그대로 전달할 값입니다.
                    """
    )
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = ConsentDocumentListResponse.class)))
    @GetMapping
    public ResponseEntity<ConsentDocumentListResponse> getCurrentDocuments() {
        return ResponseEntity.ok(consentDocumentService.getCurrentDocuments());
    }
}
