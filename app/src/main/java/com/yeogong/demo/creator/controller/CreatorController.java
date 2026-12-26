package com.yeogong.demo.creator.controller;

import java.util.function.Supplier;
import java.io.UncheckedIOException;
import java.io.OutputStream;
import java.io.IOException;
import jakarta.servlet.http.HttpServletResponse;
import com.yeogong.demo.creator.CreatorPerformanceFilter;
import com.yeogong.demo.creator.ReservationHistorySortOption;
import com.yeogong.demo.creator.dto.BulkTicketReceivedRequest;
import com.yeogong.demo.creator.dto.BulkTicketReceivedResponse;
import com.yeogong.demo.creator.dto.CreatorDashboardResponse;
import com.yeogong.demo.creator.dto.CreatorPerformanceDetailResponse;
import com.yeogong.demo.creator.dto.CreatorPerformanceResponse;
import com.yeogong.demo.creator.dto.CreatorReservationHistoryResponse;
import com.yeogong.demo.creator.dto.CreatorReservationListResponse;
import com.yeogong.demo.creator.dto.ReservationSummaryDto;
import com.yeogong.demo.creator.service.CreatorService;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.dto.request.EnableDatePreviewRequest;
import com.yeogong.demo.performance.dto.request.PerformanceRegisterRequest;
import com.yeogong.demo.performance.dto.request.PerformanceUpdateRequest;
import com.yeogong.demo.performance.dto.response.EnableDatePreviewItem;
import com.yeogong.demo.performance.service.EnableDatePreviewService;
import com.yeogong.demo.settlement.SettlementStatus;
import com.yeogong.demo.settlement.dto.CreatorSettlementListResponse;
import com.yeogong.demo.settlement.dto.SettlementItemDto;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;

@Tag(name = "Creator", description = "크리에이터 공연 관리 API (CREATOR / MASTER 권한 필요)")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/creator")
public class CreatorController {

    private final CreatorService creatorService;
    private final EnableDatePreviewService enableDatePreviewService;

    @Operation(summary = "공연 등록",
            description = "크리에이터가 새 공연을 등록합니다. 티켓·크루·회차 정보를 포함하며, 등록과 함께 1번 시즌이 만들어집니다. " +
                    "공연 시작일·종료일은 입력받지 않고 enableDates의 가장 이른·늦은 날짜로 서버가 정합니다. " +
                    "enableDates는 1개 이상·모두 현재 이후, ticketOpenDate는 첫 회차 이전이어야 합니다.")
    @ApiResponse(responseCode = "200", description = "등록 성공",
            content = @Content(schema = @Schema(implementation = CreatorPerformanceDetailResponse.class)))
    @PostMapping
    public ResponseEntity<CreatorPerformanceDetailResponse> register(
            @RequestBody @Valid PerformanceRegisterRequest request) {
        return ResponseEntity.ok(creatorService.register(request));
    }

    @Operation(summary = "회차 후보 날짜 미리보기",
            description = "공연 기간(startDate~endDate)과 요일별 시작 시각(dayMask+time, 한 요일에 회차가 여러 개면 " +
                    "항목을 여러 개)을 받아 해당 기간의 회차 일시 목록과 휴일 여부(토·일/법정공휴일)를 반환합니다. " +
                    "아무것도 저장하지 않으며, 클라이언트가 이 중 등록할 enableDate만 골라 공연 등록 API로 보냅니다. " +
                    "기간은 최대 366일입니다. 결과는 일시 오름차순이며 같은 일시는 한 번만 나옵니다. " +
                    "startDate/endDate는 회차 후보를 계산할 조회 기간일 뿐입니다 — 공연 시작일·종료일은 등록 시 " +
                    "고른 회차(enableDates)에서 서버가 정합니다. 과거 기간을 넣으면 과거 회차도 그대로 나오므로, " +
                    "등록 규칙(현재 시각 ≤ 예매 오픈 < 첫 회차)에 맞는 날짜만 골라 보내야 합니다.")
    @ApiResponse(responseCode = "200", description = "계산 성공",
            content = @Content(schema = @Schema(implementation = EnableDatePreviewItem.class)))
    @PostMapping("/enable-dates/preview")
    public ResponseEntity<List<EnableDatePreviewItem>> previewEnableDates(
            @RequestBody @Valid EnableDatePreviewRequest request) {
        return ResponseEntity.ok(enableDatePreviewService.preview(request));
    }

    @Operation(summary = "공연 수정",
            description = """
                    요청 본문의 performanceId에 해당하는 공연을 수정합니다. 요청 모양은 기존과 같고, 시즌 도입 뒤에는 아래 규칙으로 처리합니다.
                    시즌을 지정하거나 다음 시즌을 추가하려면 `PUT /api/v2/creator/update`를 쓰세요.

                    **1. 메타데이터 — 언제든 바로 반영**
                    title, venueName, region, genreUpdate, runTime, ageLimit, synopsis, 포스터·상세 이미지, crews, limitTime,
                    inquiryContent, organizer, precautions, maxReservationPerPerson, isOpenRun, KOPIS 전송 정보

                    **2. 티켓 값 — 대표 시즌(아직 끝나지 않은 가장 앞 시즌)에 반영**
                    amount·enableDates·ticketInfos·discounts·ticketOpenDate가 대상입니다(null인 필드는 변경 없음).
                    - 대표 시즌의 현재 값과 같으면(순서 무관) 변경 없음 — 메타데이터만 고칠 때 기존 티켓 값을 그대로 보내도 됩니다.
                    - 다르고 대표 시즌이 예매 전이면, 보낸 목록으로 대표 시즌을 통째로 교체합니다(같은 회차·티켓 종류·할인은 유지,
                      목록에 없는 것은 삭제, 새로 들어온 것은 추가). 예매 가능 일자는 첫 회차 이전이어야 하고, 앞뒤 시즌과 회차가 겹치면 400입니다.
                    - 다르고 대표 시즌의 예매가 이미 열렸으면 400입니다.
                    - 시즌이 없는 공연에 티켓 값을 보내면 첫 시즌을 만듭니다.
                    - v1으로는 새 시즌을 만들지 않습니다. startDate·schedules·openRunEffectiveFrom은 받지만 쓰지 않습니다
                      (시작일·종료일은 회차로 정해집니다).

                    **응답**: 수정 후 상세(대표 시즌 기준).
                    """)
    @ApiResponse(responseCode = "200", description = "수정 성공",
            content = @Content(schema = @Schema(implementation = CreatorPerformanceDetailResponse.class)))
    @PutMapping("/update")
    public ResponseEntity<CreatorPerformanceDetailResponse> update(
            @RequestBody @Valid PerformanceUpdateRequest request) {
        return ResponseEntity.ok(creatorService.update(request.getPerformanceId(), request));
    }

    @Operation(summary = "공연 삭제 요청",
            description = "공연 삭제를 관리자에게 요청합니다. 실제 삭제는 관리자가 수행합니다.")
    @ApiResponse(responseCode = "200", description = "삭제 요청 전송 성공")
    @DeleteMapping("/delete/{id}")
    public ResponseEntity<Void> delete(
            @Parameter(description = "공연 ID", required = true, example = "1")
            @PathVariable(value = "id") Long performanceId) {
        creatorService.deletePerformanceInfos(performanceId);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "내 공연 목록 조회",
            description = "커서 기반 페이지네이션으로 본인이 등록한 공연 목록을 조회합니다. " +
                    "cursorId는 직전 응답의 마지막 항목 ID를 그대로 전달하며, 첫 페이지는 0을 사용합니다. " +
                    "filter로 ONGOING(진행중)/UPCOMING(진행예정, 시작 전)/ENDED(진행중 아님)를 구분합니다 — 오픈런도 마지막 시즌 종료일(end_date)로 판정하며, " +
                    "ONGOING에는 아직 시작 전인 공연도 포함됩니다(UPCOMING은 ONGOING의 부분집합). 항상 로그인한 창작자 본인 공연만 조회됩니다.\n\n" +
                    "genre/startDate/endDate는 선택 파라미터이며, genre는 해당 장르가 걸린 공연만 남기는 단순 필터입니다.\n\n" +
                    "startDate/endDate는 두 역할을 동시에 합니다 — " +
                    "① 윈도우 필터: performance.start_date가 그 범위 안에 있는 공연만 남깁니다(마이페이지 '곧 시작하는 공연들' " +
                    "캐러셀처럼 특정 시작일 구간만 보고 싶을 때 사용). " +
                    "② filter 판정 기준 시점 치환: filter=ONGOING/ENDED 판정에 쓰이는 '현재 시각'을 endDate로, " +
                    "filter=UPCOMING 판정에 쓰이는 '현재 시각'을 startDate로 대체합니다. 둘 다 생략하면 기존처럼 " +
                    "항상 실제 현재 시각 기준으로 판정합니다.\n\n" +
                    "파라미터 조합 예시:\n" +
                    "- filter=ONGOING, genre/startDate/endDate 전부 생략 → 지금 이 순간 기준으로 진행중(시작 전 " +
                    "포함)인 본인 공연 전체.\n" +
                    "- filter=ONGOING, startDate=2026-10-01T00:00:00, endDate=2026-10-31T23:59:59 → " +
                    "start_date가 10월 안에 있는 공연들 중, '10/31 23:59:59 시점에 아직 안 끝난' 공연만.\n" +
                    "- filter=UPCOMING, startDate=2026-10-01T00:00:00(endDate 생략) → start_date가 10/1 이후인 " +
                    "공연들 중, '10/1 시점에 아직 시작 안 한' 공연만(사실상 10/1 이후 시작하는 공연 전부).\n" +
                    "- filter=ENDED, endDate=2026-09-30T23:59:59(startDate 생략) → '9/30 23:59:59 시점에 이미 " +
                    "끝난' 공연만(오픈런은 마지막 시즌까지 끝난 경우).\n" +
                    "- filter=ONGOING, genre=MUSICAL, startDate/endDate 생략 → 지금 이 순간 기준으로 진행중인 " +
                    "뮤지컬만.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = CreatorPerformanceResponse.class)))
    @GetMapping("/list/{cursorId}")
    public ResponseEntity<CreatorPerformanceResponse> getList(
            @Parameter(description = "커서 ID (첫 페이지는 0)", required = true, example = "0")
            @PathVariable(name = "cursorId") Long cursorId,
            @Parameter(description = "공연 상태 필터 — ONGOING(진행중, 시작 전 포함)/UPCOMING(진행예정, 시작 전만)/ENDED(종료)",
                    required = true, example = "ONGOING")
            @RequestParam(name = "filter", required = true) CreatorPerformanceFilter filter,
            @Parameter(description = "장르 필터 (선택)", example = "MUSICAL")
            @RequestParam(name = "genre", required = false) GenreType genre,
            @Parameter(description = "공연 시작일 윈도우 필터이자 UPCOMING 판정 기준 시점(생략 시 현재 시각) — " +
                    "이 날짜 이후 시작하는 공연만 조회 (선택)", example = "2025-01-01T00:00:00")
            @RequestParam(name = "startDate", required = false) LocalDateTime startDate,
            @Parameter(description = "공연 시작일 윈도우 필터이자 ONGOING/ENDED 판정 기준 시점(생략 시 현재 시각) — " +
                    "이 날짜 이전 시작하는 공연만 조회 (선택)", example = "2025-01-08T00:00:00")
            @RequestParam(name = "endDate", required = false) LocalDateTime endDate) {
        return ResponseEntity.ok(creatorService.getMyPerformances(cursorId, filter, genre, startDate, endDate));
    }

    @Operation(summary = "내 공연 상세 조회",
            description = "공연 ID로 본인이 등록한 공연의 상세 정보(티켓·크루 포함)를 조회합니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = CreatorPerformanceDetailResponse.class)))
    @GetMapping("/detail/{id}")
    public ResponseEntity<CreatorPerformanceDetailResponse> getDetail(
            @Parameter(description = "공연 ID", required = true, example = "1")
            @PathVariable Long id,
            @Parameter(description = "조회할 시즌 ID(선택). 생략하면 대표(현재) 시즌 기준", example = "3")
            @RequestParam(name = "seasonId", required = false) Long seasonId) {
        return ResponseEntity.ok(creatorService.getPerformanceDetail(id, seasonId));
    }

    @Operation(summary = "공연 제목 검색",
            description = "제목에 키워드가 포함된 공연을 커서 기반으로 검색합니다. 중복 공연 확인 등에 활용합니다. " +
                    "cursorId 첫 페이지는 0을 사용합니다.")
    @ApiResponse(responseCode = "200", description = "검색 성공",
            content = @Content(schema = @Schema(implementation = CreatorPerformanceResponse.class)))
    @GetMapping("/performance/search")
    public ResponseEntity<CreatorPerformanceResponse> searchPerformances(
            @Parameter(description = "검색할 공연 제목 키워드", required = true, example = "레미제라블")
            @RequestParam @NotBlank String title,
            @Parameter(description = "커서 ID (첫 페이지는 0)", example = "0")
            @RequestParam(defaultValue = "0") Long cursorId) {
        return ResponseEntity.ok(creatorService.searchPerformancesByTitle(title, cursorId));
    }

    @Operation(summary = "예매 내역 요약 조회",
            description = "공연 ID와 티켓날짜 ID(회차) 하나를 기준으로 총 결제금액·총 환불금액·수수료·최종 정산금액을 " +
                    "요약하여 반환합니다. 응답의 session은 이 ticketDateId 하나에 대한 단일 객체이며(리스트 아님), " +
                    "해당 회차에 주문 내역이 없으면 null입니다. 오픈런 공연도 동일하게 회차 하나 단위로 조회합니다 — " +
                    "월 단위로 여러 회차를 한 번에 보려면 각 ticketDateId로 여러 번 호출해야 합니다. " +
                    "본인 공연에 한해 조회 가능합니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = ReservationSummaryDto.class)))
    @GetMapping("/reservations/{performanceId}/{ticketDateId}")
    public ResponseEntity<ReservationSummaryDto> getReservations(
            @Parameter(description = "공연 ID", required = true, example = "1")
            @PathVariable Long performanceId,
            @Parameter(description = "티켓 날짜 ID (회차)", required = true, example = "5")
            @PathVariable Long ticketDateId) {
        return ResponseEntity.ok(creatorService.getReservationSummary(performanceId, ticketDateId));
    }

    @Operation(summary = "정산 내역 조회",
            description = "공연 ID와 티켓날짜 ID(회차) 하나를 기준으로 정산 내역을 조회합니다. " +
                    "정산은 회차(공연일자+시간) 하나마다 한 건씩 생성되며, 정산 예정일·공연명·공연장명·공연일자+시간· " +
                    "총 판매금액·수수료·최종 정산금액을 반환합니다. 해당 회차에 아직 정산이 생성되지 않았으면 " +
                    "본문이 비어있는 200 응답을 반환합니다. 본인 공연에 한해 조회 가능합니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = SettlementItemDto.class)))
    @GetMapping("/settlement/{performanceId}/{ticketDateId}")
    public ResponseEntity<SettlementItemDto> getSettlements(
            @Parameter(description = "공연 ID", required = true, example = "1")
            @PathVariable Long performanceId,
            @Parameter(description = "티켓 날짜 ID (회차)", required = true, example = "5")
            @PathVariable Long ticketDateId) {
        return ResponseEntity.ok(creatorService.getSettlements(performanceId, ticketDateId));}

    @Operation(summary = "전체 정산 목록 조회",
            description = "task.md 2번 — 공연+회차 하나로 좁히지 않고, 로그인한 창작자가 등록한 모든 공연에 " +
                    "걸친 정산 내역을 한 목록으로 합쳐서 조회합니다. 정산 예정일·공연명·포스터 이미지 URL· " +
                    "공연장명·회차 관람일자+시간(roundDateTime, 예매일이 아님)·총 판매금액·수수료· " +
                    "최종 정산금액·정산 처리 상태·정산 row 생성 시각(settlementCreatedAt, 이 역시 예매일이 " +
                    "아니라 정산 배치가 이 건을 만든 시각)을 포함합니다. cursorId는 직전 응답의 " +
                    "마지막 항목 settlementId를 그대로 전달하며, 첫 페이지는 0을 사용합니다. performanceId/status는 " +
                    "선택 필터입니다(생략 시 전체).")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = CreatorSettlementListResponse.class)))
    @GetMapping("/settlement/list/{cursorId}")
    public ResponseEntity<CreatorSettlementListResponse> getSettlementList(
            @Parameter(description = "커서 ID (첫 페이지는 0)", required = true, example = "0")
            @PathVariable Long cursorId,
            @Parameter(description = "공연 ID 필터 (선택, 생략 시 전체 공연)", example = "1")
            @RequestParam(name = "performanceId", required = false) Long performanceId,
            @Parameter(description = "정산 처리 상태 필터 (선택, 생략 시 전체) — PENDING(지급요청 전)/PROCESSING(지급요청 진행중)/REQUESTED(성공 — 이니시스 지급요청 접수)/FAILED(실패 — 이니시스 확인요망)")
            @RequestParam(name = "status", required = false) SettlementStatus status) {
        return ResponseEntity.ok(creatorService.getSettlementListForCreator(cursorId, status, performanceId));
    }

    @Operation(summary = "회차별 예매자 간략 리스트 조회",
            description = "공연 ID와 티켓날짜 ID(회차) 하나를 기준으로 예매자 명단을 커서 기반으로 조회합니다. " +
                    "공연명, 회차 일시, 예매자명, 연락처, 매수, 티켓 유형(고정 '일반'), 할인 유형, 예매 상태, " +
                    "티켓 수령 여부를 포함합니다. 현장에서 누가 예매했는지 확인하고 티켓 수령 체크를 하는 화면에 " +
                    "사용합니다. cursorId 첫 페이지는 0을 사용합니다. ticketReceived로 수령/미수령만 걸러 " +
                    "조회할 수 있습니다(선택, 생략 시 전체). 본인 공연에 한해 조회 가능합니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = CreatorReservationListResponse.class)))
    @GetMapping("/reservations/{performanceId}/{ticketDateId}/list/{cursorId}")
    public ResponseEntity<CreatorReservationListResponse> getReservationList(
            @Parameter(description = "공연 ID", required = true, example = "1")
            @PathVariable Long performanceId,
            @Parameter(description = "티켓 날짜 ID (회차)", required = true, example = "5")
            @PathVariable Long ticketDateId,
            @Parameter(description = "커서 ID (첫 페이지는 0)", required = true, example = "0")
            @PathVariable Long cursorId,
            @Parameter(description = "티켓 수령 여부 필터 (선택). true=수령, false=미수령 — 지정하면 결제완료(SUCCESS) 티켓만 조회된다. 생략 시 결제완료·취소 전체", example = "false")
            @RequestParam(name = "ticketReceived", required = false) Boolean ticketReceived) {
        return ResponseEntity.ok(creatorService.getReservationList(performanceId, ticketDateId, cursorId, ticketReceived));
    }

    @Operation(summary = "공연 전체 예매+취소 내역 조회",
            description = "공연 ID 하나에 대해 회차를 좁히지 않고 전체 회차의 예매+취소 내역을 커서 기반으로 " +
                    "조회합니다. 공연명, 공연장명, 회차 일시, 예매자명, 연락처, 매수, 티켓 유형(고정 '일반'), " +
                    "할인 유형, 예매 상태를 포함합니다. cursorId 첫 페이지는 0을 사용합니다. ticketReceived로 " +
                    "수령/미수령만 걸러 조회할 수 있습니다(선택, 생략 시 전체). 본인 공연에 한해 조회 가능합니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = CreatorReservationListResponse.class)))
    @GetMapping("/reservations/{performanceId}/list/{cursorId}")
    public ResponseEntity<CreatorReservationListResponse> getAllReservationHistory(
            @Parameter(description = "공연 ID", required = true, example = "1")
            @PathVariable Long performanceId,
            @Parameter(description = "커서 ID (첫 페이지는 0)", required = true, example = "0")
            @PathVariable Long cursorId,
            @Parameter(description = "티켓 수령 여부 필터 (선택). true=수령, false=미수령 — 지정하면 결제완료(SUCCESS) 티켓만 조회된다. 생략 시 결제완료·취소 전체", example = "false")
            @RequestParam(name = "ticketReceived", required = false) Boolean ticketReceived) {
        return ResponseEntity.ok(creatorService.getAllReservationHistory(performanceId, cursorId, ticketReceived));
    }

    @Operation(summary = "일괄 티켓 수령 처리",
            description = "주문 id 목록을 받아 한 번의 호출로 티켓 수령 처리합니다(주문 1건만 처리하려면 " +
                    "orderIds에 1개만 담아 호출하면 됩니다 — 별도의 단건 API는 없습니다). 기본값 false에서 " +
                    "true로만 바뀌며, 결제완료(SUCCESS) 주문만 처리할 수 있습니다 — 이미 true인 주문·결제완료가 아닌(취소 등) 주문·오늘이 실제 관람일(회차 일시)이 아닌 " +
                    "주문은 개별적으로 실패 처리됩니다. 하나가 실패해도 나머지는 계속 처리되며, 응답의 " +
                    "succeededOrderIds/failed로 항목별 결과를 확인할 수 있습니다(순차 단건 호출 중 일부만 " +
                    "처리된 채 알 수 없는 상태로 남는 문제를 없애기 위함). 본인 공연의 주문에 한해 " +
                    "처리 가능합니다.")
    @ApiResponse(responseCode = "200", description = "처리 완료 (부분 실패 포함 가능 — 응답 본문 확인)",
            content = @Content(schema = @Schema(implementation = BulkTicketReceivedResponse.class)))
    @PatchMapping("/reservations/{performanceId}/orders/ticket-received")
    public ResponseEntity<BulkTicketReceivedResponse> markTicketReceivedBulk(
            @Parameter(description = "공연 ID", required = true, example = "1")
            @PathVariable Long performanceId,
            @RequestBody @Valid BulkTicketReceivedRequest request) {
        return ResponseEntity.ok(creatorService.markTicketReceivedBulk(performanceId, request.orderIds()));
    }

    @Operation(summary = "공연 통계 대시보드 조회",
            description = "공연 ID에 해당하는 창작자 전용 통계 대시보드를 반환합니다. " +
                    "일별 예매 추이, 회차별 점유율, 유입 경로 비율, D-Day별 예매 시점, 장르·지역 평균 대비 벤치마크를 포함합니다. " +
                    "본인 공연에 한해 조회 가능합니다.")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = CreatorDashboardResponse.class)))
    @GetMapping("/dashboard/{performanceId}")
    public ResponseEntity<CreatorDashboardResponse> getDashboard(
            @Parameter(description = "공연 ID", required = true, example = "1")
            @PathVariable Long performanceId,
            @Parameter(description = "조회할 시즌 ID(선택). 생략하면 대표(현재) 시즌 기준(벤치마크의 비교군 평균은 공연 단위)", example = "3")
            @RequestParam(name = "seasonId", required = false) Long seasonId) {
        return ResponseEntity.ok(creatorService.getDashboard(performanceId, seasonId));
    }

    @Operation(summary = "예매 내역 CSV 다운로드",
            description = "공연 ID와 티켓날짜 ID(회차) 하나에 해당하는 예매 내역 전체를 CSV 파일로 반출합니다. " +
                    "오픈런 공연도 동일하게 회차 하나 단위로 반출합니다. 마지막 할인명 열은 적용된 할인별 수량이며 " +
                    "(예: 국가유공자2 / 학생1) 할인이 없으면 공란입니다. 본인 공연에 한해 다운로드 가능합니다.")
    @ApiResponse(responseCode = "200", description = "CSV 파일 반환",
            content = @Content(mediaType = "text/csv"))
    @GetMapping("/reservations/export/{performanceId}/{ticketDateId}")
    public void exportReservations(
            @Parameter(description = "공연 ID", required = true, example = "1")
            @PathVariable Long performanceId,
            @Parameter(description = "티켓 날짜 ID (회차)", required = true, example = "5")
            @PathVariable Long ticketDateId,
            @Parameter(hidden = true) HttpServletResponse response) {
        creatorService.exportReservationsCsv(performanceId, ticketDateId,
                csvOutput(response, "reservations_" + performanceId + "_" + ticketDateId + ".csv"));
    }

    @Operation(summary = "예매 내역 CSV 다운로드 (공연 단위)",
            description = "공연 ID 하나에 해당하는 예매 내역을 CSV 파일로 반출합니다. fromDate/toDate를 " +
                    "생략하면 공연 전체 회차를 반출하며(기본값), 둘 중 하나 이상 지정하면 해당 회차 " +
                    "(enableDate 기준) 범위만 반출합니다 — 오픈런처럼 누적 회차가 많은 공연에서 범위를 " +
                    "좁혀 받을 때 사용합니다. 마지막 할인명 열은 적용된 할인별 수량이며(예: 국가유공자2 / 학생1) " +
                    "할인이 없으면 공란입니다. 본인 공연에 한해 다운로드 가능합니다.")
    @ApiResponse(responseCode = "200", description = "CSV 파일 반환",
            content = @Content(mediaType = "text/csv"))
    @GetMapping("/reservations/export/{performanceId}")
    public void exportReservationsByPerformance(
            @Parameter(description = "공연 ID", required = true, example = "1")
            @PathVariable Long performanceId,
            @Parameter(description = "회차 범위 시작 (선택, 생략 시 공연 전체)", example = "2025-07-01T00:00:00")
            @RequestParam(name = "fromDate", required = false) LocalDateTime fromDate,
            @Parameter(description = "회차 범위 끝 (선택, 생략 시 공연 전체)", example = "2025-07-31T23:59:59")
            @RequestParam(name = "toDate", required = false) LocalDateTime toDate,
            @Parameter(hidden = true) HttpServletResponse response) {
        creatorService.exportReservationsCsv(performanceId, fromDate, toDate,
                csvOutput(response, "reservations_" + performanceId + ".csv"));
    }

    // CSV를 응답 스트림에 바로 쓴다(전체를 byte[]로 만들지 않는다). 헤더는 서비스가 소유권 검증을 통과한 뒤 스트림을 열 때
    // 정한다 — 먼저 정하면 권한 오류 응답에도 파일 다운로드 헤더가 붙는다. 상태 코드·헤더·본문은 예전 byte[] 응답과 같다.
    private static Supplier<OutputStream> csvOutput(HttpServletResponse response, String filename) {
        return () -> {
            response.setStatus(HttpServletResponse.SC_OK);
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"");
            response.setContentType("text/csv; charset=UTF-8");
            try {
                return response.getOutputStream();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        };
    }

    @Operation(summary = "전체 예매자 통합 목록 조회",
            description = "task.md 1번 — 공연 하나로 좁히지 않고, 로그인한 창작자가 등록한 모든 공연에 걸친 " +
                    "예매+취소 내역을 한 목록으로 조회합니다. 공연명, 포스터 이미지 URL, 공연 장르 목록(최대 " +
                    "3개), 장소명, 공연 시간(회차, 예매일이 아니라 실제 관람일), 예매 상태, 예매자 이름, 매수, " +
                    "좌석타입(고정 '일반'), 연락처, 결제수단, 공연 날짜까지 남은 일수(D-day), 공연 ID를 " +
                    "포함합니다(추가 지시 2번, 6-3 리뷰 반영으로 포스터/장르 추가). " +
                    "**cursorId는 orderId가 아니라 offset(건너뛴 개수)입니다** — 첫 페이지는 0, 다음 페이지는 " +
                    "응답의 nextCursorId를 그대로 넘기면 됩니다(어떤 정렬 옵션이든 항상 정확하게 동작하려면 " +
                    "offset 방식이어야 합니다). sort로 정렬 기준을 고를 수 있고(생략 시 예매일 오래된순, " +
                    "BUYER_NAME_ASC는 예매자 이름 오름차순), " +
                    "performanceId(선택)로 그중 한 공연으로 좁혀볼 수 있고, ticketReceived(선택)로 " +
                    "수령/미수령만 걸러 조회할 수 있습니다(생략 시 전체).")
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = CreatorReservationHistoryResponse.class)))
    @GetMapping("/reservations/list/{cursorId}")
    public ResponseEntity<CreatorReservationHistoryResponse> getAllReservationsForCreator(
            @Parameter(description = "커서 — orderId가 아니라 offset(건너뛴 개수). 첫 페이지는 0",
                    required = true, example = "0")
            @PathVariable Long cursorId,
            @Parameter(description = "공연 ID 필터 (선택, 생략 시 전체 공연)", example = "1")
            @RequestParam(name = "performanceId", required = false) Long performanceId,
            @Parameter(description = "티켓 수령 여부 필터 (선택). true=수령, false=미수령 — 지정하면 결제완료(SUCCESS) 티켓만 조회된다. 생략 시 결제완료·취소 전체", example = "false")
            @RequestParam(name = "ticketReceived", required = false) Boolean ticketReceived,
            @Parameter(description = "정렬 옵션 (선택, 생략 시 예매일 오래된순, BUYER_NAME_ASC는 예매자 이름 오름차순)")
            @RequestParam(name = "sort", required = false) ReservationHistorySortOption sort) {
        return ResponseEntity.ok(
                creatorService.getAllReservationsForCreator(cursorId, performanceId, ticketReceived, sort));
    }
}
