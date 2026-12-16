package com.yeogong.demo.performance.controller;

import com.yeogong.demo.favorite.PerformanceType;
import com.yeogong.demo.performance.dto.reponse.AutoCompleteResponse;
import com.yeogong.demo.performance.dto.reponse.ImminentPerformanceResponse;
import com.yeogong.demo.performance.dto.reponse.MainBannerPerformanceDto;
import com.yeogong.demo.performance.dto.reponse.PerformanceDetail;
import com.yeogong.demo.performance.dto.reponse.PerformanceListDto;
import com.yeogong.demo.performance.dto.reponse.ResponsePerformanceDto;
import com.yeogong.demo.performance.dto.request.PerformancePageRequest;
import com.yeogong.demo.performance.dto.request.PerformanceRegisterRequest;
import com.yeogong.demo.performance.dto.request.PerformanceUpdateRequest;
import com.yeogong.demo.performance.service.MainBannerCacheService;
import com.yeogong.demo.performance.service.PerformanceRegisterService;
import com.yeogong.demo.performance.service.PerformanceService;
import com.yeogong.demo.performance.service.PerformanceUpdateService;
import com.yeogong.demo.member.service.MemberService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import okhttp3.Response;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

@Tag(name = "Performance", description = "공연 API")
@RestController
@RequiredArgsConstructor
@RequestMapping("/performances")
public class PerformanceController {

    private final PerformanceService performanceService;
    private final MemberService memberService;
    private final MainBannerCacheService mainBannerCacheService;

    // ── 선택적 인증 (조회 — 비로그인 접근 가능) ──────────────────────────

    @Operation(summary = "공연 목록 조회",
            description = "페이지네이션 및 다양한 필터로 공연 목록을 조회합니다.\n\n" +
                    "**인증 선택적** — 비로그인으로도 접근할 수 있습니다. " +
                    "로그인한 경우 Authorization 헤더(Bearer JWT)를 첨부하면 항목마다 isFavorite이 채워집니다.\n\n" +
                    "**정렬/커서** — `sort`를 생략하면 시작일 가까운 순(IMMINENT)입니다. `LATEST`는 최신 등록순, " +
                    "`PRICE_ASC`는 최저가순(가격 없음은 0원)입니다. 다음 페이지는 같은 `sort`와 함께 직전 응답의 " +
                    "`cursorId`를 보내고, IMMINENT는 `cursorStartDate`, PRICE_ASC는 `cursorPrice`를 함께 보냅니다. " +
                    "첫 페이지는 커서를 생략하거나 cursorId=0입니다.\n\n" +
                    "**쿼리 파라미터로 전달** — keyword·genre처럼 한글이나 `&`, `+`, `#` 등 특수문자가 " +
                    "포함될 수 있는 값은 클라이언트에서 URL 인코딩(percent-encoding)해서 전달해야 합니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = ResponsePerformanceDto.class)))
    @GetMapping
    public ResponseEntity<ResponsePerformanceDto> getPerformances(
            @ParameterObject @Valid PerformancePageRequest pageRequest) {
        Long memberId = memberService.securityMemberIdOrNull();
        return ResponseEntity.ok(performanceService.getPerformances(pageRequest, memberId));
    }

    @Operation(summary = "공연 상세 조회",
            description = "공연 ID로 공연 상세 정보(크루·티켓 일정 포함)를 조회합니다. 회차·가격·할인·기간은 " +
                    "seasonId로 고른 시즌(생략 시 대표 시즌) 기준이며, seasons에 최근~지난 시즌 목록이 내려갑니다.\n\n" +
                    "**인증 선택적** — 비로그인으로도 접근할 수 있습니다. " +
                    "로그인한 경우 Authorization 헤더(Bearer JWT)를 첨부하면 isFavorite이 채워집니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = PerformanceDetail.class)))
    @GetMapping("/{id}")
    public ResponseEntity<PerformanceDetail> getPerformanceDetail(
            @Parameter(description = "공연 ID", required = true, example = "1")
            @PathVariable(name = "id") Long id,
            @Parameter(description = "조회할 시즌 ID(선택). 생략하면 대표(현재) 시즌 기준. 응답의 seasons[].seasonId 값을 넘긴다", example = "3")
            @RequestParam(name = "seasonId", required = false) Long seasonId) {
        Long memberId = memberService.securityMemberIdOrNull();
        return ResponseEntity.ok(performanceService.getPerformanceDetail(id, memberId, seasonId));
    }

    @Operation(summary = "공연명,지역명 기반으로 자동 검색어 완성 하는 api (국내/해외 통합)",
            description = "키워드로 시작하는 공연명,장소명을 or 조건으로 탐색해서 최대 10개 반환합니다.\n\n" +
                    "구현 방식은 부분 일치 방식으로 전방,후방, 중간 모두 가능합니다.\n"+
                    "국내 공연과 해외 공연을 함께 검색하며, 각 항목의 performanceType(PERFORMANCE/OVERSEA)으로 " +
                    "국내/해외 여부를 구분할 수 있습니다.\n" +
                    "쿼리 파라미터 performanceType을 지정하면 해당 종류(국내/해외)만 탐색합니다. 생략하면 둘 다 탐색합니다.\n" +
                    "**인증 선택적** — 비로그인으로도 접근할 수 있습니다. " +
                    "로그인한 경우 Authorization 헤더(Bearer JWT)를 첨부하세요.")
    @ApiResponse(responseCode = "200", description = "자동 완성 목록 반환",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = AutoCompleteResponse.class))))
    @GetMapping("/autoComplete/{keyword}")
    public ResponseEntity<List<AutoCompleteResponse>> autoComplete(
            @Parameter(description = "자동 완성 키워드 (URL 인코딩)", required = true, example = "레미")
            @PathVariable(name = "keyword") String keyword,
            @Parameter(description = "국내/해외 분기 (생략 시 국내+해외 통합 검색)", example = "PERFORMANCE")
            @RequestParam(name = "performanceType", required = false) PerformanceType performanceType) {
        String decoded = URLDecoder.decode(keyword, StandardCharsets.UTF_8);
        return ResponseEntity.ok(performanceService.autoComplete(decoded, performanceType));
    }

    @Operation(summary = "개인 취향에 맞는 공연제공",
            description = "개인이 설정해논 관심장르,지역 을 or로 하여서 서버 기준 자정시각을 보다 종료일짜가" +
                    "뒤인 공연들에 대한 데이터를 제공합니다.\n\n" +
                    "**인증 선택적** — 비로그인으로도 접근할 수 있습니다(task.md 2번). 비로그인 요청은 " +
                    "서울/연극 공연 중 공연 시작일이 D-7 이내(현재~7일 후)인 것만, 시작일이 가까운 순으로 " +
                    "3건 고정된 기본 추천을 받습니다. 로그인한 경우 Authorization 헤더(Bearer JWT)를 " +
                    "첨부하면 회원의 관심장르/지역 기반 추천이 적용됩니다.")
    @ApiResponse(responseCode = "200", description = "자동 완성 목록 반환",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = PerformanceListDto.class))))
    @GetMapping("/recommend")
    public ResponseEntity<List<PerformanceListDto>> recommend() {
        return ResponseEntity.ok(performanceService.getMemberRecommendPerformance());
    }

    @Operation(summary = "공연임박 목록 조회",
            description = "공연 시작일이 현재부터 D-7 이내(7일 후까지)인 공연을 시작일이 가까운 순으로 " +
                    "커서 페이지네이션 조회합니다. region/genre 제한 없이 전체 대상입니다.\n\n" +
                    "**인증 선택적** — 비로그인으로도 접근할 수 있고, 로그인한 경우 Authorization 헤더(Bearer JWT)를 " +
                    "첨부하면 회원이 차단한 공연이 제외되고 항목마다 isFavorite이 채워집니다(task.md 7·8번). 정렬 기준이 start_date라, " +
                    "cursorId 하나만으로는 다음 페이지를 정할 수 없습니다 — 응답의 cursorId/cursorStartDate를 " +
                    "그대로 다음 요청의 cursorId/cursorStartDate로 전달하세요. 첫 페이지는 둘 다 생략(또는 " +
                    "cursorId=0)하면 됩니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = ImminentPerformanceResponse.class)))
    @GetMapping("/imminent")
    public ResponseEntity<ImminentPerformanceResponse> imminent(
            @Parameter(description = "커서 ID — 직전 응답의 cursorId (첫 페이지는 생략 또는 0)", example = "0")
            @RequestParam(defaultValue = "0") Long cursorId,
            @Parameter(description = "커서 시작일 — 직전 응답의 cursorStartDate (첫 페이지는 생략)",
                    example = "2025-01-05T19:00:00")
            @RequestParam(required = false) LocalDateTime cursorStartDate) {
        return ResponseEntity.ok(performanceService.getImminentPerformances(
                cursorId, cursorStartDate, memberService.securityMemberIdOrNull()));
    }

    @Operation(summary = "메인 배너 공연 목록 조회",
            description = "메인 배너에 노출할 국내 공연을 최대 5건 반환합니다. 아직 예매가 열리지 않은 공연 중 " +
                    "예매 오픈 시점(ticketOpenDate)이 현재와 가장 가까운 순으로 고르며, 창작자가 직접 등록한 공연을 " +
                    "먼저 채우고 5건에 못 미치면 남은 자리를 KOPIS 수집 공연으로 채웁니다(창작자 등록 공연이 항상 " +
                    "앞에 옵니다).\n\n" +
                    "**인증 불필요** — 회원과 무관한 공용 목록입니다. 서버 메모리에 캐시되어 최대 10분 늦게 " +
                    "반영될 수 있습니다. 해당하는 공연이 없으면 빈 배열을 200으로 반환합니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(array = @ArraySchema(schema = @Schema(implementation = MainBannerPerformanceDto.class))))
    @GetMapping("/main-banner")
    public ResponseEntity<List<MainBannerPerformanceDto>> mainBanner() {
        return ResponseEntity.ok(mainBannerCacheService.getMainBannerPerformances());
    }
}
