package com.yeogong.demo.performance.overseas.controller;

import com.yeogong.demo.member.service.MemberService;
import com.yeogong.demo.performance.overseas.dto.OverseaPageRequest;
import com.yeogong.demo.performance.overseas.dto.OverseaResponseDto;
import com.yeogong.demo.performance.overseas.service.OverseaPerformanceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@Tag(name = "Overseas Performance", description = "해외 공연 API")
@RestController
@RequiredArgsConstructor
@RequestMapping("/overseas/performances")
public class OverseaPerformanceController {

    private final OverseaPerformanceService overseaPerformanceService;
    private final MemberService memberService;

    @Operation(summary = "해외 공연 목록 조회",
            description = "커서 기반 페이지네이션 및 필터(키워드, 국가, 공연 시작일 범위)로 해외 공연 목록을 조회합니다. " +
                    "장르/가격 필터는 제공하지 않습니다.\n\n" +
                    "**정렬은 항상 공연 시작일(startDate) 내림차순(최신순)** 입니다 — startDate/endDate " +
                    "필터를 주든 안 주든 동일합니다. 정렬 기준이 id가 아니라 startDate라 cursorId 하나만으로는 " +
                    "다음 페이지를 정할 수 없습니다 — 응답 목록 마지막 항목의 id/startDate를 그대로 다음 " +
                    "요청의 cursorId/cursorStartDate로 전달하세요. 첫 페이지는 둘 다 생략(또는 cursorId=0)하면 됩니다.\n\n" +
                    "**startDate/endDate 기간 필터는 둘 다 함께 보내야 합니다** — 하나만 보내면 400입니다. " +
                    "둘 다 생략하면(기간 미지정) 전체 대상에서 최신순으로 내려줍니다.\n\n" +
                    "**인증 선택적** — 비로그인으로도 접근할 수 있습니다. " +
                    "로그인한 경우 Authorization 헤더(Bearer JWT)를 첨부하면 항목마다 isFavorite이 채워집니다.\n\n" +
                    "**쿼리 파라미터로 전달** — keyword처럼 한글이나 `&`, `+`, `#` 등 특수문자가 " +
                    "포함될 수 있는 값은 클라이언트에서 URL 인코딩(percent-encoding)해서 전달해야 합니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = OverseaResponseDto.class)))
    @GetMapping
    public ResponseEntity<OverseaResponseDto> getPerformances(
            @ParameterObject @Valid OverseaPageRequest request) {
        Long memberId = memberService.securityMemberIdOrNull();
        return ResponseEntity.ok(overseaPerformanceService.getPerformances(request, memberId));
    }

    // 자동완성은 국내/해외를 통합해 GET /api/performances/autoComplete/{keyword} 하나로 제공한다.
    // 응답의 performanceType 필드로 국내(PERFORMANCE)/해외(OVERSEA) 여부를 구분할 수 있다.

    // 해외 공연 상세 조회(GET /{id})는 제거됨 — 앱이 해외 공연 상세 화면을 두지 않기로 하면서,
    // 목록/즐겨찾기 카드가 필요한 값(url/venueName/startDate/countryTag)을 이미 직접 내려주므로
    // 상세 화면으로 이동할 일 자체가 없다(task.md 5-1).
}
