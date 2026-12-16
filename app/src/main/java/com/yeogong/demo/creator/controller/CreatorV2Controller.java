package com.yeogong.demo.creator.controller;

import com.yeogong.demo.creator.dto.CreatorDashboardResponseV2;
import com.yeogong.demo.creator.dto.CreatorPerformanceDetailResponseV2;
import com.yeogong.demo.creator.service.CreatorService;
import com.yeogong.demo.performance.dto.request.PerformanceRegisterRequestV2;
import com.yeogong.demo.performance.dto.request.PerformanceUpdateRequestV2;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * v2 전용 크리에이터 엔드포인트 — v1({@link CreatorController})에 있는 지역(area→region, #138)·
 * 대시보드 D-Day(구간→값별 카운트, #154), 공연 수정 요청의 시즌 지정·diff 형식 breaking 변경만 모아둔다. 등록/조회 로직 자체는
 * {@link CreatorService}의 기존 메서드(v1)를 그대로 재사용하고, 요청·응답 모양만 다르다
 * (api-versioning 스킬 참고).
 */
@Tag(name = "Creator V2", description = "크리에이터 공연 관리 API (v2 — 지역 필드가 region, 대시보드 D-Day가 값별 카운트)")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v2/creator")
public class CreatorV2Controller {

    private final CreatorService creatorService;

    @Operation(summary = "공연 등록 (v2)",
            description = "v1(`POST /api/v1/creator`)과 같은 동작이되, 지역 필드가 `area`가 아니라 " +
                    "`region`입니다(#138). 일반 공연은 `startDate`를 보내도 무시하고 `enableDates` 중 가장 이른 " +
                    "일시로 서버가 자동 계산합니다(오픈런은 `startDate` 필수). 일반 공연은 " +
                    "`현재 시각 ≤ ticketOpenDate < 첫 회차` 순서를 지켜야 하며 위반 시 400입니다.")
    @ApiResponse(responseCode = "200", description = "등록 성공",
            content = @Content(schema = @Schema(implementation = CreatorPerformanceDetailResponseV2.class)))
    @PostMapping
    public ResponseEntity<CreatorPerformanceDetailResponseV2> register(
            @RequestBody @Valid PerformanceRegisterRequestV2 request) {
        return ResponseEntity.ok(creatorService.registerV2(request));
    }

    @Operation(summary = "공연 수정 (v2)",
            description = """
                    요청 본문의 performanceId에 해당하는 공연을 시즌 단위로 수정합니다. v1(`PUT /api/v1/creator/update`)과 달리 seasonId로 대상 시즌을 고르고
                    티켓 값을 diff로 보냅니다. 상세 조회(GET /api/v1/creator/detail/{id}?seasonId=) 응답을 기준으로 바꿀 값만 보냅니다.

                    **용어**
                    - 시즌: 회차·티켓 종류·할인·좌석 수의 묶음. 일반 공연은 1개, 오픈런은 여러 개가 이어집니다.
                    - 활성 시즌: 아직 끝나지 않은 가장 앞 시즌(모두 끝났으면 가장 최근 시즌). seasonId 없이 조회한 상세의
                      startDate·endDate·ticketOpenDate·회차·가격이 이 시즌 값입니다. 시작일·종료일은 입력받지 않고 회차로 정해집니다.

                    **1. 메타데이터 — 언제든 바로 반영**
                    title, venueName, region, genreUpdate, runTime, ageLimit, synopsis, 포스터·상세 이미지, crews, limitTime,
                    inquiryContent, organizer, precautions, maxReservationPerPerson, isOpenRun

                    **2. 시즌 수정 — seasonId로 대상 시즌을 고른다**
                    seasonId는 상세 응답 ticketAccount.seasons[].seasonId(지금 보고 있는 시즌은 ticketAccount.selectedSeasonId) 값입니다.
                    - seasonId 있음: 그 시즌의 amount·ticketDates·ticketInfos·discounts(diff)와 ticketOpenDate를 고칩니다.
                      과거·현재·미래 시즌 모두 같은 규칙 — **그 시즌의 예매 가능 일자 전에만** 고칠 수 있고, 지났으면 400
                      (값을 바꾸지 않고 그대로 보내면 통과).
                    - seasonId 없음 + 티켓 값 있음: 마지막 시즌 뒤에 **새 시즌을 만듭니다(오픈런만, 일반 공연은 400)**.
                      ticketDates의 추가 항목(id 없음)이 새 시즌 회차(필수, 마지막 시즌 마지막 회차 이후·현재 이후),
                      ticketOpenDate가 새 시즌 예매 가능 일자(필수, 새 시즌 첫 회차 이전)입니다.
                      amount·ticketInfos·discounts를 생략하면 이전 시즌 값을 이어받습니다.
                    - seasonId 없음 + 티켓 값 없음: 시즌은 그대로 두고 메타데이터만 고칩니다.

                    **3. 티켓 값 — diff 방식(출연진 crews와 같은 규칙)**
                    ticketDates·ticketInfos·discounts에는 바뀌는 항목만 담습니다. 목록이 null이면 변경 없음, 목록에 없는 항목은 그대로 둡니다.
                    - id 없음 → 추가 / id 있음 → 변경(값은 전부 채워 보냄) / id + deleted=true → 삭제(실제 삭제)
                    - id는 상세 응답의 ticketDates[].id, ticketAccount.seasons[].ticketInfos[].id, ticketAccount.seasons[].discounts[].id 값입니다.
                    - amount(회차당 좌석 수)는 단일 값이며 null이면 변경 없음. 이미 예매된 매수보다 적게 줄일 수 없습니다.
                    - 예매 가능 일자 전 시즌에는 구매가 막혀 있어 주문이 없으므로, 회차 삭제·일시 변경에 별도 제약은 없습니다.
                    - 반영 후 회차·티켓 종류는 최소 1개, 할인은 최대 5개(값은 시즌 최저가 기준 검증).
                    - 시즌 시작일·종료일은 남은 회차로 다시 계산되며, 앞뒤 시즌과 기간이 겹치면 400입니다.

                    **4. isOpenRun 전환**
                    언제든 바꿀 수 있습니다. 일반 공연을 오픈런으로 바꾼 뒤 2번 규칙(seasonId 없이)으로 다음 시즌을 이어 붙일 수 있습니다.

                    **응답**: 수정 후 상세(v2 상세와 같은 모양, 활성 시즌 기준). 시즌 목록은 ticketAccount.seasons에 최근 → 지난 시즌 순으로 담깁니다.
                    """)
    @ApiResponse(responseCode = "200", description = "수정 성공",
            content = @Content(schema = @Schema(implementation = CreatorPerformanceDetailResponseV2.class)))
    @PutMapping("/update")
    public ResponseEntity<CreatorPerformanceDetailResponseV2> update(
            @RequestBody @Valid PerformanceUpdateRequestV2 request) {
        return ResponseEntity.ok(creatorService.updateV2(request.getPerformanceId(), request));
    }

    @Operation(summary = "내 공연 상세 조회 (v2)",
            description = "v1(`GET /api/v1/creator/detail/{id}`)과 같은 정보를 조회하되, 지역 필드가 " +
                    "`area`가 아니라 `region`입니다(#138).")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = CreatorPerformanceDetailResponseV2.class)))
    @GetMapping("/detail/{id}")
    public ResponseEntity<CreatorPerformanceDetailResponseV2> getDetail(
            @Parameter(description = "공연 ID", required = true, example = "1")
            @PathVariable Long id) {
        return ResponseEntity.ok(creatorService.getPerformanceDetailV2(id));
    }

    @Operation(summary = "공연 통계 대시보드 조회 (v2)",
            description = "v1(`GET /api/v1/creator/dashboard/{performanceId}`)과 같은 정보를 조회하되, " +
                    "`ddayDistribution`이 구간 묶음(`D-30+` 등) 대신 D-Day 값별 건수입니다(#154).")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = CreatorDashboardResponseV2.class)))
    @GetMapping("/dashboard/{performanceId}")
    public ResponseEntity<CreatorDashboardResponseV2> getDashboard(
            @Parameter(description = "공연 ID", required = true, example = "1")
            @PathVariable Long performanceId) {
        return ResponseEntity.ok(creatorService.getDashboardV2(performanceId));
    }
}
