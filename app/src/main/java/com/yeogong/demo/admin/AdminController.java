package com.yeogong.demo.admin;

import com.yeogong.demo.admin.batch.dto.JobInstanceSummaryDto;
import com.yeogong.demo.banner.BannerService;
import com.yeogong.demo.banner.dto.BannerCreateRequest;
import com.yeogong.demo.banner.dto.BannerListResponse;
import com.yeogong.demo.banner.dto.BannerResponse;
import com.yeogong.demo.banner.dto.BannerUpdateRequest;
import com.yeogong.demo.consent.service.ConsentDocumentService;
import com.yeogong.demo.consent.dto.ConsentDocumentCreateRequest;
import com.yeogong.demo.consent.dto.ConsentDocumentListRequest;
import com.yeogong.demo.consent.dto.ConsentDocumentListResponse;
import com.yeogong.demo.consent.dto.ConsentDocumentResponse;
import com.yeogong.demo.admin.batch.dto.JobRestartResultDto;
import com.yeogong.demo.admin.batch.service.BatchJobAdminService;
import com.yeogong.demo.admin.dto.*;
import com.yeogong.demo.admin.service.AdminOrderService;
import com.yeogong.demo.admin.service.AdminService;
import com.yeogong.demo.admin.dto.AdminMonthlyCreatorRevenueDto;
import com.yeogong.demo.admin.dto.KeywordStatusDto;
import com.yeogong.demo.outbox.service.InboxEventService;
import com.yeogong.demo.outbox.dto.InboxEventDetailResponse;
import com.yeogong.demo.outbox.dto.InboxEventListRequest;
import com.yeogong.demo.outbox.dto.InboxEventListResponse;
import com.yeogong.demo.inquiry.InquiryService;
import com.yeogong.demo.inquiry.dto.InquiryDetailResponse;
import com.yeogong.demo.inquiry.dto.InquiryListRequest;
import com.yeogong.demo.inquiry.dto.InquiryListResponse;
import com.yeogong.demo.inquiry.dto.InquiryUpdateRequest;
import com.yeogong.demo.appversion.AppPlatform;
import com.yeogong.demo.appversion.service.AppVersionService;
import com.yeogong.demo.appversion.dto.AppVersionCreateRequest;
import com.yeogong.demo.appversion.dto.AppVersionResponse;
import com.yeogong.demo.appversion.dto.AppVersionUpdateRequest;
import com.yeogong.demo.notice.service.NoticeService;
import com.yeogong.demo.notice.dto.NoticeCreateRequest;
import com.yeogong.demo.notice.dto.NoticeDetailResponse;
import com.yeogong.demo.notice.dto.NoticeListRequest;
import com.yeogong.demo.notice.dto.NoticeListResponse;
import com.yeogong.demo.notice.dto.NoticeUpdateRequest;
import com.yeogong.demo.report.dto.ReportDetailResponse;
import com.yeogong.demo.report.dto.ReportListRequest;
import com.yeogong.demo.report.dto.ReportListResponse;
import com.yeogong.demo.report.dto.ReportProcessRequest;
import com.yeogong.demo.report.service.ReportService;
import com.yeogong.demo.payment.dto.AdminOrderRefundRequest;
import com.yeogong.demo.payment.dto.PaymentCancelResponse;
import com.yeogong.demo.settlement.service.SettlementAdminService;
import com.yeogong.demo.settlement.dto.SettlementDetailResponse;
import com.yeogong.demo.settlement.dto.SettlementListRequest;
import com.yeogong.demo.settlement.dto.SettlementListResponse;
import com.yeogong.demo.settlement.dto.SettlementTransferResultUpdateRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.parameters.RequestBody;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@Tag(name = "Admin", description = "관리자 API (MASTER 권한 필요)")
@RestController
@RequiredArgsConstructor
@RequestMapping("/admin")
public class AdminController {

    private final AdminService adminService;
    private final AdminOrderService adminOrderService;
    private final NoticeService noticeService;
    private final BannerService bannerService;
    private final ConsentDocumentService consentDocumentService;
    private final AppVersionService appVersionService;
    private final InquiryService inquiryService;
    private final BatchJobAdminService batchJobAdminService;
    private final InboxEventService inboxEventService;
    private final ReportService reportService;
    private final SettlementAdminService settlementAdminService;

    @Operation(summary = "대시보드 요약 조회 (관리자)",
            description = """
                    관리자 메인 화면에 필요한 6개 지표를 한 번에 반환합니다.

                    - **todaySalesCount**: 오늘 생성되어 SUCCESS 처리된 주문 수 (무료/100% 할인 즉시 확정 주문 포함, 생성일 기준)
                    - **todayRevenue**: 오늘 SUCCESS/CANCEL 처리된 주문의 paidAmount 합계 (CANCEL은 환불 후 남은 금액이라 순매출 기준)
                    - **activeAudienceCount**: 현재 가입중인 관객 수 (memberType == AUDIENCE && memberStatus != DELETED)
                    - **activeCreatorCount**: 현재 가입중인 창작자 수 (memberType == CREATOR && memberStatus != DELETED)
                    - **pendingCreatorCount**: 승인 대기중인 창작자 수 (memberType == CREATOR && memberStatus == PENDING)
                    - **onSalePerformanceCount**: 현재 판매중인 공연 수 — 삭제되지 않은 창작자 공연(KOPIS 제외) 중 \
                    start_date ~ end_date(마지막 시즌 종료일) 사이에 현재 시각이 포함된 것만 카운트
                    """,
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = AdminDashboardResponse.class)))
    @GetMapping("/dashboard")
    public ResponseEntity<AdminDashboardResponse> getDashboard() {
        return ResponseEntity.ok(adminService.getDashboard());
    }

    @Operation(summary = "공연 목록 조회 (관리자)",
            description = "커서 기반 페이지네이션으로 공연 목록을 조회합니다. " +
                    "장르(GenreType)·지역·삭제여부·회원·제목으로 필터링 가능합니다. " +
                    "cursorId는 직전 응답의 마지막 항목 ID를 그대로 전달하며, 첫 페이지는 0을 사용합니다.\n\n" +
                    "**쿼리 파라미터로 전달** — title처럼 한글이나 `&`, `+`, `#` 등 특수문자가 " +
                    "포함될 수 있는 값은 클라이언트에서 URL 인코딩(percent-encoding)해서 전달해야 합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = AdminPerformanceListResponse.class)))
    @GetMapping("/performance/list")
    public ResponseEntity<AdminPerformanceListResponse> searchPerformanceList(
            @ParameterObject @Valid AdminPerformanceListRequest request) {
        return ResponseEntity.ok(adminService.searchPerformanceList(request));
    }

    @Operation(summary = "공연 상세 조회 (관리자)",
            description = "공연 ID로 공연 상세 정보(티켓·크루·작성자 포함)를 조회합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = AdminPerformanceDetailResponse.class)))
    @GetMapping("/performance/detail")
    public ResponseEntity<AdminPerformanceDetailResponse> getPerformanceDetail(
            @Parameter(description = "공연 ID", required = true, example = "1")
            @RequestParam Long performanceId,
            @Parameter(description = "조회할 시즌 ID(선택). 생략하면 대표(현재) 시즌 기준", example = "3")
            @RequestParam(name = "seasonId", required = false) Long seasonId) {
        return ResponseEntity.ok(adminService.getPerformanceDetail(performanceId, seasonId));
    }

    @Operation(summary = "공연 통계 조회 (관리자)",
            description = "공연 ID 하나에 대해 총 예매 수·총 매출·취소율과 회차별(ticketDate) 예매 현황을 " +
                    "조회합니다. 회차별로는 예매/취소 건수·매출 외에도 공연 날짜, 총 판매 좌석수(SUCCESS 매수), " +
                    "현재 예매 인원(PENDING+SUCCESS 매수), 잔여 인원(정원-현재 예매 인원), 판매 상태" +
                    "(판매예정/판매중/판매종료)를 함께 내려줍니다. 공연 상세 조회(`/admin/performance/detail`)와는 " +
                    "별개의 API입니다 — 관리자 콘솔의 공연 상세 화면에서 이 performanceId를 기반으로 필요할 때 " +
                    "추가 호출해 지연 로딩하는 용도로 분리했습니다. 창작자 전용 통계" +
                    "(`/creator/dashboard/{performanceId}`)를 참조해 만든 기능이지만, 창작자 API와 달리 본인 소유 " +
                    "공연 여부를 검증하지 않고 모든 공연을 조회할 수 있습니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = AdminPerformanceStatisticsResponse.class)))
    @GetMapping("/performance/{performanceId}/statistics")
    public ResponseEntity<AdminPerformanceStatisticsResponse> getPerformanceStatistics(
            @Parameter(description = "공연 ID", required = true, example = "1")
            @PathVariable Long performanceId,
            @Parameter(description = "조회할 시즌 ID(선택). 생략하면 대표(현재) 시즌 기준", example = "3")
            @RequestParam(name = "seasonId", required = false) Long seasonId) {
        return ResponseEntity.ok(adminService.getPerformanceStatistics(performanceId, seasonId));
    }

    @Operation(summary = "공연 삭제 (관리자)",
            description = "공연 ID에 해당하는 공연을 조건 없이 즉시 삭제합니다. " +
                    "크리에이터의 삭제 요청(Inquiry)과는 별개로 동작하며, 요청 승인을 통한 삭제가 필요하면 " +
                    "PATCH /admin/inquiry/{id}를 사용하세요.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "삭제 성공")
    @DeleteMapping("/performance/{id}")
    public ResponseEntity<Void> deletePerformance(
            @Parameter(description = "공연 ID", required = true, example = "1")
            @PathVariable Long id) {
        adminService.deletePerformance(id);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "회원 목록 조회 (관리자)",
            description = "커서 기반 페이지네이션으로 회원 목록을 조회합니다. " +
                    "유형·상태·키워드로 필터링 가능합니다. " +
                    "cursorId는 직전 응답의 마지막 항목 ID를 그대로 전달하며, 첫 페이지는 0을 사용합니다.\n\n" +
                    "**쿼리 파라미터로 전달** — keyword처럼 한글이나 `&`, `+`, `#` 등 특수문자가 " +
                    "포함될 수 있는 값은 클라이언트에서 URL 인코딩(percent-encoding)해서 전달해야 합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = AdminMemberListResponse.class)))
    @GetMapping("/member/list")
    public ResponseEntity<AdminMemberListResponse> getMemberList(
            @ParameterObject @Valid AdminMemberListRequest request) {
        return ResponseEntity.ok(adminService.getMemberList(request));
    }

    @Operation(summary = "회원 상세 조회 (관리자)",
            description = "회원 ID로 회원 상세 정보를 조회합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = AdminMemberResponse.class)))
    @GetMapping("/member/detail")
    public ResponseEntity<AdminMemberResponse> memberDetail(
            @Parameter(description = "회원 ID", required = true, example = "1")
            @RequestParam Long memberId) {
        return ResponseEntity.ok(adminService.getMemberDetail(memberId));
    }

    @Operation(summary = "회원 상태 변경 (관리자)",
            description = "회원 상태 전이 이벤트(APPROVE / FREEZE / UNFREEZE / BAN)를 적용합니다. " +
                    "현재 상태에서 허용되지 않는 이벤트면 400으로 거부됩니다 (예: PENDING 상태에 BAN은 불가 — 가입 거절은 회원 삭제로 처리).",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "변경 성공")
    @PostMapping("/member/change")
    public ResponseEntity<Void> changeMember(
            @RequestBody AdminMemberChangeRequest request) {
        adminService.changeMemberStatus(request);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "회원 구매/주문 내역 목록 조회 (관리자)",
            description = "특정 회원(memberId, 일반/창작자 공통 — 구매자 기준)의 주문 목록을 커서 기반으로 조회합니다. " +
                    "cursorId는 직전 응답의 마지막 항목(orderId)을 그대로 전달하며, 첫 페이지는 0을 사용합니다. " +
                    "결제수단은 PortOne에 실시간 조회하므로, PortOne에 아직 결제 기록이 없거나 조회가 실패하면 null입니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = AdminOrderListResponse.class)))
    @GetMapping("/order/list")
    public ResponseEntity<AdminOrderListResponse> getMemberOrderList(
            @ParameterObject @Valid AdminOrderListRequest request) {
        return ResponseEntity.ok(adminOrderService.getMemberOrderList(request));
    }

    @Operation(summary = "주문 상세 조회 (관리자)",
            description = "주문 ID로 상세 정보를 조회합니다. 목록 조회의 정보(예매번호·예매일·결제수단·예매자 정보)에 " +
                    "더해 할인금·최종 결제금액·주문상태·환불금·환불일시를 포함합니다. " +
                    "할인금은 order 생성 시점에 저장된 할인 종류/값을 바탕으로 한 역산 추정치입니다(정확한 원가는 저장되지 않음).",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = AdminOrderDetailResponse.class)))
    @GetMapping("/order/detail")
    public ResponseEntity<AdminOrderDetailResponse> getOrderDetail(
            @Parameter(description = "주문 ID", required = true, example = "1")
            @RequestParam Long orderId) {
        return ResponseEntity.ok(adminOrderService.getOrderDetail(orderId));
    }

    @Operation(summary = "주문 취소 (관리자, PENDING 전용)",
            description = "PENDING 상태인 주문을 관리자 권한으로 취소합니다 — PENDING 만료 배치와 동일한 로직을 " +
                    "재사용합니다(PortOne에 결제 기록이 있으면 PortOne 취소 후 웹훅이 DB를 확정하고, 없으면 즉시 " +
                    "DB를 FAIL로 확정합니다). PENDING이 아닌 주문에 호출하면 400으로 거부됩니다. " +
                    "이미 결제가 완료(SUCCESS)된 주문을 취소하려면 PATCH /admin/order/{orderId}/refund를 사용하세요.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "취소 성공")
    @PostMapping("/order/{orderId}/cancel")
    public ResponseEntity<Void> cancelPendingOrder(
            @Parameter(description = "주문 ID", required = true, example = "1")
            @PathVariable Long orderId) {
        adminOrderService.cancelPendingOrder(orderId);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "주문 환불 (관리자, SUCCESS→CANCEL)",
            description = "SUCCESS 상태인 주문을 관리자 권한으로 환불 처리합니다. amount는 관람일까지 남은 일수 " +
                    "기준 환불 정책으로 계산된 예상 환불액과 일치해야 합니다(일반 회원 취소와 동일한 정책 검증). " +
                    "PortOne 취소 요청까지만 이 API가 처리하며, 실제 주문 상태(CANCEL) 확정은 뒤이어 도착하는 " +
                    "PortOne 웹훅에서 이뤄집니다. PENDING 상태인 주문은 대상이 아니며 " +
                    "POST /admin/order/{orderId}/cancel을 사용하세요.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "환불 요청 성공",
            content = @Content(schema = @Schema(implementation = PaymentCancelResponse.class)))
    @PatchMapping("/order/{orderId}/refund")
    public ResponseEntity<PaymentCancelResponse> refundOrder(
            @Parameter(description = "주문 ID", required = true, example = "1")
            @PathVariable Long orderId,
            @Valid @org.springframework.web.bind.annotation.RequestBody AdminOrderRefundRequest request) {
        return ResponseEntity.ok(adminOrderService.refundOrder(orderId, request));
    }

    @Operation(summary = "월별 크리에이터 결제·취소 내역 조회 (관리자)",
            description = "해당 월(1일~말일) 기준으로 크리에이터별·공연별 결제 총액 및 취소 총액을 조회합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공")
    @GetMapping("/revenue/monthly")
    public ResponseEntity<List<AdminMonthlyCreatorRevenueDto>> getMonthlyRevenue(
            @Parameter(description = "조회 연도", required = true, example = "2025")
            @RequestParam int year,
            @Parameter(description = "조회 월 (1~12)", required = true, example = "6")
            @RequestParam int month) {
        return ResponseEntity.ok(adminService.getMonthlyRevenue(year, month));
    }

    @Operation(
            summary = "검색어 키워드 업데이트",
            description = """
                    KeywordType별 키워드 목록을 원하는 상태로 갱신합니다.

                    **처리 규칙**
                    - 요청 목록에 포함된 키워드 → 활성 상태 유지 (신규면 저장, 이전에 삭제됐으면 restore)
                    - 요청 목록에서 빠진 기존 키워드 → soft delete (DB `deleted=true`, Redis에서 제거)
                    - DB 저장 완료 후 Redis에 반영됩니다.

                    **타입별 허용값** (허용값 외 다른 값을 넣으면 400으로 거부. 대소문자·철자까지 \
                    아래 값과 완전히 동일해야 하며 앞뒤 공백도 허용되지 않습니다)
                    - GENRE: PLAY·MUSICAL·CHILDREN_FAMILY·SCHOOL·FESTIVAL·DAEHAKRO (대학로도 장르 키워드)
                    - OVERSEA: US·GB·EU·ETC
                    - FREE: 무료 — 이 값 하나만 사용. 대응하는 필터 파라미터는 없고, 프론트에서 공연 조회 \
                    API를 price=0으로 호출하는 용도의 라벨입니다.
                    """,
            security = @SecurityRequirement(name = "bearerAuth")
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "업데이트 성공 — 업데이트 후 활성 상태인 키워드 목록 반환",
                    content = @Content(
                            mediaType = "application/json",
                            examples = @ExampleObject(
                                    name = "활성 키워드 응답 예시",
                                    value = """
                                            {
                                              "GENRE": ["MUSICAL", "PLAY", "CHILDREN_FAMILY"],
                                              "FREE":  ["무료"]
                                            }
                                            """
                            )
                    )
            ),
            @ApiResponse(
                    responseCode = "400",
                    description = "GENRE/OVERSEA/FREE에 허용되지 않는 값이 포함된 경우",
                    content = @Content(
                            mediaType = "application/json",
                            examples = @ExampleObject(
                                    value = """
                                            {
                                              "message": "올바르지 못한 데이터가 존재합니다 GENRE-UNKNOWN_GENRE"
                                            }
                                            """
                            )
                    )
            )
    })
    @RequestBody(
            required = true,
            content = @Content(
                    mediaType = "application/json",
                    schema = @Schema(implementation = AdminUpdateSearchKeyword.class),
                    examples = {
                            @ExampleObject(
                                    name = "GENRE + FREE 동시 업데이트",
                                    summary = "두 타입을 한 번에 갱신",
                                    value = """
                                            {
                                              "keywords": {
                                                "GENRE": ["MUSICAL", "PLAY", "CHILDREN_FAMILY"],
                                                "FREE":  ["무료"]
                                              }
                                            }
                                            """
                            ),
                            @ExampleObject(
                                    name = "GENRE만 업데이트",
                                    summary = "GENRE 타입만 변경 (다른 타입은 그대로)",
                                    value = """
                                            {
                                              "keywords": {
                                                "GENRE": ["MUSICAL"]
                                              }
                                            }
                                            """
                            ),
                            @ExampleObject(
                                    name = "GENRE 전체 비활성화",
                                    summary = "빈 배열 전달 시 해당 타입 키워드 전체 soft delete",
                                    value = """
                                            {
                                              "keywords": {
                                                "GENRE": []
                                              }
                                            }
                                            """
                            ),
                            @ExampleObject(
                                    name = "GENRE(대학로 포함) + OVERSEA 업데이트",
                                    summary = "대학로는 GENRE의 DAEHAKRO, OVERSEA는 CountryTag 상수명만 허용",
                                    value = """
                                            {
                                              "keywords": {
                                                "GENRE": ["MUSICAL", "PLAY", "DAEHAKRO"],
                                                "OVERSEA": ["US", "GB", "EU", "ETC"]
                                              }
                                            }
                                            """
                            ),
                            @ExampleObject(
                                    name = "FREE 업데이트",
                                    summary = "FREE는 \"무료\" 하나만 허용",
                                    value = """
                                            {
                                              "keywords": {
                                                "FREE": ["무료"]
                                              }
                                            }
                                            """
                            )
                    }
            )
    )
    @PostMapping("/keyword")
    public ResponseEntity<Map<KeywordType, List<String>>> updateSearchKeyword(
            @org.springframework.web.bind.annotation.RequestBody AdminUpdateSearchKeyword adminUpdateSearchKeyword) {
        return ResponseEntity.ok(adminService.updateSearchKeyword(adminUpdateSearchKeyword));
    }

    @Operation(
            summary = "검색어 키워드 조회",
            description = """
                    KeywordType별 활성/비활성 키워드 목록을 반환합니다.

                    - `active`  : 현재 Redis에 적재되어 검색에 사용 중인 키워드
                    - `inactive`: soft delete되어 검색에서 제외된 키워드

                    DB 기준으로 조회하므로 Redis 상태와 항상 동기화됩니다.
                    """,
            security = @SecurityRequirement(name = "bearerAuth")
    )
    @ApiResponses({
            @ApiResponse(
                    responseCode = "200",
                    description = "조회 성공",
                    content = @Content(
                            mediaType = "application/json",
                            examples = @ExampleObject(
                                    name = "응답 예시",
                                    value = """
                                            {
                                              "GENRE": {
                                                "active":   ["MUSICAL", "PLAY", "DAEHAKRO"],
                                                "inactive": ["CHILDREN_FAMILY"]
                                              },
                                              "FREE": {
                                                "active":   ["무료"],
                                                "inactive": []
                                              },
                                              "OVERSEA": {
                                                "active":   ["US", "GB", "EU", "ETC"],
                                                "inactive": []
                                              }
                                            }
                                            """
                            )
                    )
            )
    })
    @GetMapping("/keyword")
    public ResponseEntity<Map<KeywordType, KeywordStatusDto>> getSearchKeyword() {
        return ResponseEntity.ok(adminService.getKeyword());
    }

    @Operation(
            summary = "문의 목록 조회 (관리자)",
            description = "커서 기반으로 전체 문의를 조회합니다. type·status·createDate 필터 사용 가능. " +
                    "cursorId는 직전 응답 마지막 항목의 ID를 전달하며, 첫 페이지는 0입니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = InquiryListResponse.class)))
    @GetMapping("/inquiry/list")
    public ResponseEntity<InquiryListResponse> getInquiryList(@ParameterObject @Valid InquiryListRequest request) {
        return ResponseEntity.ok(inquiryService.getAdminList(request));
    }

    @Operation(summary = "문의 상세 조회 (관리자)",
            description = "문의 ID로 전체 내용을 조회합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = InquiryDetailResponse.class)))
    @GetMapping("/inquiry/{id}")
    public ResponseEntity<InquiryDetailResponse> getInquiryDetail(
            @Parameter(description = "문의 ID", required = true, example = "1")
            @PathVariable Long id) {
        return ResponseEntity.ok(inquiryService.getAdminDetail(id));
    }

    @Operation(summary = "문의 처리 (관리자)",
            description = """
                    문의에 처리 이벤트(COMPLETE / REJECT)를 적용합니다. PENDING 상태의 문의에만 적용할 수 있고,
                    이미 COMPLETED/REJECTED로 종료된 문의에 다시 보내면 400으로 거부됩니다.

                    `responseContent`(응답 내용)는 COMPLETE/REJECT 모든 처리에 공통 필수입니다. 처리한
                    관리자(응답자)와 처리 시각(응답일자)은 서버가 자동으로 함께 기록합니다.

                    - **MEMBER_STATUS + COMPLETE**: `memberEvent` 필드 필수. 해당 회원에 상태 전이 이벤트를 적용합니다 (APPROVE / FREEZE / UNFREEZE / BAN). 허용되지 않는 전이면 400으로 거부됩니다.
                    - **MEMBER_STATUS + REJECT**: `rejectReason` 필드 필수. 대상 회원 row를 하드 삭제합니다(재신청 여지 없음). 삭제 직전 회원이 여전히 PENDING인지 다시 확인하며, 아니라면(이미 승인·정지 등으로 상태가 바뀐 경우) 거부됩니다. 삭제 전에 뽑아둔 이메일로 거절사유를 담은 안내 메일이 발송됩니다(비동기).
                    - **PERFORMANCE_CHECK / PERFORMANCE_DUPLICATE + COMPLETE**: `inquiryRefId` 공연을 soft delete 처리합니다.
                    - **PERFORMANCE_CHECK / PERFORMANCE_DUPLICATE + REJECT**: 별도 처리 없이 문의만 REJECTED로 닫습니다.
                    - **GENERAL**: COMPLETE/REJECT 모두 별도 처리 없이 문의 상태만 변경합니다.
                    """,
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "처리 성공")
    @PatchMapping("/inquiry/{id}")
    public ResponseEntity<Void> updateInquiry(
            @Parameter(description = "문의 ID", required = true, example = "1")
            @PathVariable Long id,
            @Valid @org.springframework.web.bind.annotation.RequestBody InquiryUpdateRequest request) {
        inquiryService.updateInquiry(id, request);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "공고 등록 (관리자)",
            description = """
                    공고를 새로 등록합니다. 등록한 관리자(id/email)가 작성자로 함께 저장됩니다.
                    type(CANCEL_REFUND_FREE / CANCEL_REFUND_PAID / SETTLEMENT_GUIDE / APP_UPDATE / URGENT /
                    MAINTENANCE), title, content, expireDate(모든 타입 공통 필수)를 저장하며, 특정 공연에
                    종속되지 않는 전역 공고입니다.

                    memberType(적용 대상자), appVersionId(연결할 앱 버전 — "이 공지를 보려면 앱이
                    최소 이 버전 이상이어야 한다"는 의미)도 타입과 무관하게 모든 공고 공통 필수입니다.
                    appVersionId는 `GET /admin/app-version`(이력 조회, 최신순) 결과 중에서 골라
                    넘깁니다.

                    APP_UPDATE/URGENT/MAINTENANCE 타입은 `GET /notice/urgent` 폴링 조회 대상입니다.

                    - **APP_UPDATE**: updatePolicy(RECOMMENDED/FORCED) 필수, targetPlatforms 필수
                      (IOS/ANDROID만 허용, ALL 불가 — 웹은 업데이트 강제 대상이 될 수 없음).
                    - **URGENT**: updatePolicy는 지정할 수 없음, targetPlatforms 필수(IOS/ANDROID/ALL 허용).
                    - **MAINTENANCE**(서버 점검): updatePolicy는 지정할 수 없음, targetPlatforms 필수
                      (IOS/ANDROID/ALL 허용), maintenanceStartDate 필수(점검 시작 일시 — 종료는 expireDate를
                      재사용). 등록 즉시 차단되는 게 아니라 maintenanceStartDate~expireDate 구간에만 요청이
                      503으로 차단됩니다. 차단 여부는 서버별 로컬 캐시(최대 10분)로 확인하며, 등록·수정·삭제하면
                      캐시가 바로 비워지고 점검 시작·종료 시각에도 캐시가 맞춰 만료돼 제때 반영됩니다. 서버가 여러
                      대면 무효화 이벤트를 받지 않은 서버는 최대 10분 늦을 수 있습니다(docs/MAINTENANCE_MODE_FLOW.md 참고).
                    - **그 외 타입**: updatePolicy/targetPlatforms/maintenanceStartDate 전부 지정할 수 없음.
                    """,
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "등록 성공")
    @PostMapping("/notice")
    public ResponseEntity<Void> saveNotice(
            @Valid @org.springframework.web.bind.annotation.RequestBody NoticeCreateRequest request) {
        adminService.saveNotice(request);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "공고 목록 조회 (관리자)",
            description = "커서 기반 페이지네이션으로 공고 목록을 조회합니다. 작성자(id/email)를 포함하며, " +
                    "type·expireDate로 필터링 가능합니다. cursorId는 직전 응답의 마지막 항목 ID를 그대로 " +
                    "전달하며, 첫 페이지는 0을 사용합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = NoticeListResponse.class)))
    @GetMapping("/notice")
    public ResponseEntity<NoticeListResponse> getNoticeList(@ParameterObject @Valid NoticeListRequest request) {
        return ResponseEntity.ok(noticeService.getAdminList(request));
    }

    @Operation(summary = "공고 상세 조회 (관리자)",
            description = "공고 ID로 작성자(id/email)를 포함한 전체 내용을 조회합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = NoticeDetailResponse.class)))
    @GetMapping("/notice/{id}")
    public ResponseEntity<NoticeDetailResponse> getNoticeDetail(
            @Parameter(description = "공고 ID", required = true, example = "1")
            @PathVariable Long id) {
        return ResponseEntity.ok(noticeService.getAdminDetail(id));
    }

    @Operation(summary = "공고 수정 (관리자)",
            description = "기존 공고 행을 그대로 수정합니다(이력을 새로 쌓지 않음). 등록 시와 동일한 " +
                    "타입별 updatePolicy/targetPlatforms/maintenanceStartDate 규칙이 적용됩니다. " +
                    "MAINTENANCE 타입(서버 점검) 공고도 이 API로 수정합니다 — 별도의 점검 전용 " +
                    "엔드포인트는 없습니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "수정 성공")
    @PatchMapping("/notice/{id}")
    public ResponseEntity<Void> updateNotice(
            @Parameter(description = "공고 ID", required = true, example = "1")
            @PathVariable Long id,
            @Valid @org.springframework.web.bind.annotation.RequestBody NoticeUpdateRequest request) {
        noticeService.updateNotice(id, request);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "공고 삭제 (관리자)",
            description = "공고를 하드 삭제합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "삭제 성공")
    @DeleteMapping("/notice/{id}")
    public ResponseEntity<Void> deleteNotice(
            @Parameter(description = "공고 ID", required = true, example = "1")
            @PathVariable Long id) {
        noticeService.deleteNotice(id);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "홈 배너 등록 (관리자)",
            description = "홈 하단 배너 캐러셀에 노출할 배너를 등록합니다. 등록한 관리자가 작성자로 " +
                    "함께 저장됩니다. imageUrl/exposureStartDate/exposureEndDate/title/content는 " +
                    "필수, linkUrl만 선택입니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "등록 성공")
    @PostMapping("/banner")
    public ResponseEntity<Void> saveBanner(
            @Valid @org.springframework.web.bind.annotation.RequestBody BannerCreateRequest request) {
        bannerService.save(request);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "홈 배너 목록 조회 (관리자)",
            description = "노출 기간과 무관하게 전체 배너 목록을 노출 종료 일시(exposureEndDate) " +
                    "오름차순으로 반환합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = BannerListResponse.class)))
    @GetMapping("/banner")
    public ResponseEntity<BannerListResponse> getBannerList() {
        return ResponseEntity.ok(bannerService.getAdminList());
    }

    @Operation(summary = "홈 배너 상세 조회 (관리자)",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = BannerResponse.class)))
    @GetMapping("/banner/{id}")
    public ResponseEntity<BannerResponse> getBannerDetail(
            @Parameter(description = "배너 ID", required = true, example = "1")
            @PathVariable Long id) {
        return ResponseEntity.ok(bannerService.getDetail(id));
    }

    @Operation(summary = "홈 배너 수정 (관리자)",
            description = "기존 배너 행을 수정합니다. imageUrl/linkUrl/exposureStartDate/" +
                    "exposureEndDate는 전량 교체(보낸 값 그대로 반영, null도 null로 저장)이지만, " +
                    "title/content는 예외로 null을 보내면 기존 값을 그대로 유지합니다 — 지우고 " +
                    "싶으면 빈 문자열(\"\")을 보내야 합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "수정 성공")
    @PatchMapping("/banner/{id}")
    public ResponseEntity<Void> updateBanner(
            @Parameter(description = "배너 ID", required = true, example = "1")
            @PathVariable Long id,
            @Valid @org.springframework.web.bind.annotation.RequestBody BannerUpdateRequest request) {
        bannerService.update(id, request);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "홈 배너 삭제 (관리자)",
            description = "배너를 soft delete로 즉시 내립니다(하드 삭제 아님). 연결된 이미지의 " +
                    "S3File도 함께 soft-delete됩니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "삭제 성공")
    @DeleteMapping("/banner/{id}")
    public ResponseEntity<Void> deleteBanner(
            @Parameter(description = "배너 ID", required = true, example = "1")
            @PathVariable Long id) {
        bannerService.delete(id);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "약관 본문 등록 (관리자)",
            description = """
                    약관 타입(SERVICE_TERMS/PRIVACY_POLICY/AGE_OVER_14/MARKETING)별 본문을
                    등록합니다. 등록과 수정을 구분하지 않는 단일 API입니다 — 같은 타입에 이미 현재
                    버전이 있으면 그 버전을 폐기(deleted=true)하고 새 버전(version = 직전 버전 + 0.1,
                    최초 등록은 1.0)으로 교체합니다. 그 타입에 대해 현재 동의(agreed=true) 상태였던
                    회원 전원은 새 문서를 대상으로 agreed=false로 자동 초기화됩니다(다시 동의를
                    받아야 함 — 동의했던 시각 자체는 보존됩니다).
                    """,
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "등록 성공")
    @PostMapping("/consent-document")
    public ResponseEntity<Void> registerConsentDocument(
            @Valid @org.springframework.web.bind.annotation.RequestBody ConsentDocumentCreateRequest request) {
        consentDocumentService.register(request);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "약관 본문 목록 조회 (관리자)",
            description = "폐기된 과거 버전까지 포함한 전체 이력을 커서 기반으로 조회합니다. 현재 " +
                    "유효한 버전만 필요하면 공개 API(GET /consent-document)를 사용하세요. cursorId는 " +
                    "직전 응답의 마지막 항목 ID를 그대로 전달하며, 첫 페이지는 0을 사용합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = ConsentDocumentListResponse.class)))
    @GetMapping("/consent-document")
    public ResponseEntity<ConsentDocumentListResponse> getConsentDocumentList(
            @ParameterObject @Valid ConsentDocumentListRequest request) {
        return ResponseEntity.ok(consentDocumentService.getAdminList(request));
    }

    @Operation(summary = "약관 본문 상세 조회 (관리자)",
            description = "폐기(deleted=true)된 과거 버전도 id로 조회할 수 있습니다 — 그 시점에 회원이 " +
                    "실제로 동의한 문구를 감사 목적으로 확인할 수 있어야 하기 때문입니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = ConsentDocumentResponse.class)))
    @GetMapping("/consent-document/{id}")
    public ResponseEntity<ConsentDocumentResponse> getConsentDocumentDetail(
            @Parameter(description = "약관 문서 ID", required = true, example = "1")
            @PathVariable Long id) {
        return ResponseEntity.ok(consentDocumentService.getDetail(id));
    }

    @Operation(summary = "앱 버전 등록 (관리자)",
            description = "플랫폼별 앱 버전을 새로 등록합니다(append-only — 기존 이력은 수정/삭제되지 않습니다). " +
                    "version은 semver(MAJOR.MINOR.PATCH, 예: 1.2.3) 형식의 문자열을 직접 입력합니다 — " +
                    "형식이 다르거나 같은 플랫폼에 이미 등록된 버전과 값이 같으면 400으로 거부됩니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "등록 성공")
    @PostMapping("/app-version")
    public ResponseEntity<Void> registerAppVersion(
            @Valid @org.springframework.web.bind.annotation.RequestBody AppVersionCreateRequest request) {
        appVersionService.registerVersion(request);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "앱 버전 업데이트 내역 수정 (관리자)",
            description = "등록된 앱 버전의 updateNote(업데이트 내역)만 수정합니다. platform/version/" +
                    "appliedDate는 append-only 이력의 정체성이라 바꿀 수 없고, 오타 등을 바로잡는 " +
                    "용도로 updateNote만 수정 가능합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "수정 성공")
    @PatchMapping("/app-version/{id}")
    public ResponseEntity<Void> updateAppVersionNote(
            @Parameter(description = "앱 버전 ID", required = true, example = "1")
            @PathVariable Long id,
            @Valid @org.springframework.web.bind.annotation.RequestBody AppVersionUpdateRequest request) {
        appVersionService.updateNote(id, request);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "앱 버전 이력 조회 (관리자)",
            description = "등록된 앱 버전 이력을 적용일자 최신순으로 조회합니다. platform을 넘기면 해당 " +
                    "플랫폼만, 생략하면 전체 플랫폼을 반환합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = AppVersionResponse.class)))
    @GetMapping("/app-version")
    public ResponseEntity<List<AppVersionResponse>> getAppVersionHistory(
            @Parameter(description = "플랫폼 필터")
            @RequestParam(required = false) AppPlatform platform) {
        return ResponseEntity.ok(appVersionService.getHistory(platform));
    }

    @Operation(summary = "배치 JobInstance 목록 조회 (관리자)",
            description = "각 JobInstance를 가장 최근 JobExecution 기준 이름·상태로 조회합니다. " +
                    "onlyIncomplete=true(기본값)면 COMPLETED가 아닌 것만 반환합니다 — " +
                    "미완료(실패/중단 등)된 배치를 찾는 용도입니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = JobInstanceSummaryDto.class)))
    @GetMapping("/batch/job-instances")
    public ResponseEntity<List<JobInstanceSummaryDto>> getJobInstances(
            @Parameter(description = "true면 COMPLETED가 아닌 JobInstance만 반환")
            @RequestParam(defaultValue = "true") boolean onlyIncomplete) {
        List<JobInstanceSummaryDto> result = onlyIncomplete
                ? batchJobAdminService.findIncompleteJobInstances()
                : batchJobAdminService.findAllJobInstances();
        return ResponseEntity.ok(result);
    }

    @Operation(summary = "배치 JobInstance 재실행 (관리자)",
            description = "지정한 JobInstance를 JobOperator#restart로 재실행합니다 — 새 JobInstance를 " +
                    "만드는 게 아니라 같은 JobInstance에 새 JobExecution을 이어붙이는 restart 방향입니다. " +
                    "이래야 Spring Batch가 이전 실행의 Job/Step ExecutionContext(파티션 range 등)를 " +
                    "그대로 복원해서 씁니다. 이미 COMPLETED거나 현재 실행 중이면 400으로 거부됩니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "재실행 성공",
            content = @Content(schema = @Schema(implementation = JobRestartResultDto.class)))
    @ApiResponse(responseCode = "400", description = "JobInstance가 없거나, 이미 COMPLETED거나, 실행 중이라 재실행 불가")
    @PostMapping("/batch/job-instances/{jobInstanceId}/restart")
    public ResponseEntity<JobRestartResultDto> restartBatchJob(
            @Parameter(description = "재실행할 JobInstance ID", required = true, example = "12")
            @PathVariable Long jobInstanceId) {
        return ResponseEntity.ok(batchJobAdminService.restart(jobInstanceId));
    }

    @Operation(summary = "실패 이벤트 목록 조회 (관리자)",
            description = "outbox → CDC → RabbitMQ → inbox_event 파이프라인의 처리 이력을 커서 기반으로 " +
                    "조회합니다(옛 failed_event 기반 API를 inbox_event로 완전히 대체했습니다 — URL은 " +
                    "하위 호환을 위해 유지). status(RECEIVED/DONE/FAILED/IGNORED)·eventType으로 " +
                    "필터링 가능합니다. status=RECEIVED 중 leaseUntil이 지난 건은 처리 도중 멈춘 이벤트로, " +
                    "retry/complete 대상입니다. cursorId는 직전 응답의 마지막 항목 ID를 그대로 전달하며, " +
                    "첫 페이지는 0을 사용합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = InboxEventListResponse.class)))
    @GetMapping("/failed-event/list")
    public ResponseEntity<InboxEventListResponse> getFailedEventList(
            @ParameterObject @Valid InboxEventListRequest request) {
        return ResponseEntity.ok(inboxEventService.getList(request));
    }

    @Operation(summary = "실패 이벤트 상세 조회 (관리자)",
            description = "inbox 이벤트 ID로 상세 정보를 조회합니다. payload는 JSON으로 파싱해서 반환하며, " +
                    "파싱할 수 없는 경우 문자열 그대로 반환합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = InboxEventDetailResponse.class)))
    @GetMapping("/failed-event/{id}")
    public ResponseEntity<InboxEventDetailResponse> getFailedEventDetail(
            @Parameter(description = "inbox 이벤트 ID", required = true, example = "1")
            @PathVariable Long id) {
        return ResponseEntity.ok(inboxEventService.getDetail(id));
    }

    @Operation(summary = "실패 이벤트 확인 처리 (관리자)",
            description = "FAILED 상태이거나, 처리 도중 멈춘 RECEIVED 상태(leaseUntil이 지남)의 이벤트를 " +
                    "IGNORED(확인 완료, 재실행하지 않음) 상태로 변경합니다. DONE/이미 IGNORED이거나 아직 처리 중인 " +
                    "RECEIVED(leaseUntil이 지나지 않음)에 요청하면 400으로 거부됩니다. 지급요청(SETTLEMENT_TRANSFER) 이벤트는 " +
                    "조회만 되고 확인 처리는 400입니다 — 정산 관리의 재시도·결과 정정 API가 inbox를 함께 바꿉니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "처리 성공")
    @PatchMapping("/failed-event/{id}/complete")
    public ResponseEntity<Void> completeFailedEvent(
            @Parameter(description = "inbox 이벤트 ID", required = true, example = "1")
            @PathVariable Long id) {
        inboxEventService.acknowledge(id);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "실패 이벤트 재실행 (관리자)",
            description = "저장된 payload로 원래 소비 로직을 다시 수행하고, 성공하면 DONE으로 표시합니다. " +
                    "재호출해도 안전하다고 확인된 타입(MEMBER_UPDATE/MEMBER_DELETE/R2_OBJECT_UPLOAD/" +
                    "MAINTENANCE_REDIS_EVICT/INQUIRY_CREATED_SLACK/PERFORMANCE_DETAIL_CACHE_EVICT/" +
                    "URGENT_NOTICE_CACHE_EVICT/PERFORMANCE_AUTOCOMPLETE_SYNC/PLATFORM_PARTNER_REGISTER/" +
                    "PLATFORM_PARTNER_UPDATE/CREATOR_WHITELIST_BYPASS_SLACK/PAYMENT_WEBHOOK_REORDER_SLACK/TICKET_NOTIFICATION/" +
                    "PERFORMANCE_NOTICE_NOTIFICATION/USER_LOG/USER_LOG_BATCH)만 지원합니다. FCM 알림은 기기가 읽음 여부로 " +
                    "중복을 거르므로 다시 보내도 됩니다. 메일 2종은 한 번만 시도하므로 재실행하지 않습니다. 지급요청" +
                    "(SETTLEMENT_TRANSFER)은 재실행하지 않고 정산 관리의 재시도 API를 씁니다. " +
                    "처리 도중 멈춘 RECEIVED(leaseUntil이 지남)는 타입과 관계없이 매일 03시 정리 배치가 FAILED로 바꿉니다. " +
                    "대상은 FAILED 상태이거나, 처리 도중 멈춘 RECEIVED 상태(leaseUntil이 지남)의 이벤트입니다. " +
                    "그 외 타입이거나 DONE/IGNORED, 아직 처리 중인 RECEIVED는 400으로 거부됩니다 — 그 경우 확인만 " +
                    "남기려면 complete API를 쓰세요.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "재실행 성공(자동으로 DONE 처리됨)")
    @ApiResponse(responseCode = "400", description = "재실행을 지원하지 않는 eventType이거나, FAILED도 멈춘 RECEIVED도 아닌 건")
    @PatchMapping("/failed-event/{id}/retry")
    public ResponseEntity<Void> retryFailedEvent(
            @Parameter(description = "inbox 이벤트 ID", required = true, example = "1")
            @PathVariable Long id) {
        inboxEventService.retry(id);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "신고 목록 조회 (관리자)",
            description = "커서 기반으로 전체 공연 신고를 조회합니다. status·createDate·performanceId 필터 사용 가능. " +
                    "cursorId는 직전 응답 마지막 항목의 ID를 전달하며, 첫 페이지는 0입니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = ReportListResponse.class)))
    @GetMapping("/report/list")
    public ResponseEntity<ReportListResponse> getReportList(@ParameterObject @Valid ReportListRequest request) {
        return ResponseEntity.ok(reportService.getAdminList(request));
    }

    @Operation(summary = "신고 상세 조회 (관리자)",
            description = "신고 ID로 신고자·사유·처리상태·신고당한 공연(제목·창작자)·처리 이력을 조회합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = ReportDetailResponse.class)))
    @GetMapping("/report/{id}")
    public ResponseEntity<ReportDetailResponse> getReportDetail(
            @Parameter(description = "신고 ID", required = true, example = "1")
            @PathVariable Long id) {
        return ResponseEntity.ok(reportService.getAdminDetail(id));
    }

    @Operation(summary = "신고 처리 (관리자)",
            description = """
                    신고에 처리 이벤트(COMPLETE / REJECT)를 적용합니다. PENDING 상태의 신고에만 적용할 수 있고,
                    이미 COMPLETED/REJECTED로 종료된 신고에 다시 보내면 400으로 거부됩니다.

                    - opinion(처리한 관리자의 소견)은 필수이며, 처리한 관리자는 인증 정보로 자동 기록됩니다.
                    - 신고자·창작자에 대한 처리 결과 메일 발송은 하지 않습니다(task.md 1번).
                    """,
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "처리 성공")
    @PatchMapping("/report/{id}")
    public ResponseEntity<Void> processReport(
            @Parameter(description = "신고 ID", required = true, example = "1")
            @PathVariable Long id,
            @Valid @org.springframework.web.bind.annotation.RequestBody ReportProcessRequest request) {
        reportService.process(id, request);
        return ResponseEntity.ok().build();
    }

    @Operation(summary = "정산 목록 조회 (관리자)",
            description = "커서 기반으로 전체 정산 내역을 조회합니다. createDate(생성일)·keyword(정산 대상 회원의 " +
                    "닉네임/이메일 부분 일치)·status(PENDING(지급요청 전)/PROCESSING(지급요청 진행중)/REQUESTED(성공 — 이니시스 지급요청 접수)/FAILED(실패 — 이니시스 확인요망)) 필터 사용 가능. cursorId는 직전 응답 " +
                    "마지막 항목의 ID를 전달하며, 첫 페이지는 0입니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = SettlementListResponse.class)))
    @GetMapping("/settlement/list")
    public ResponseEntity<SettlementListResponse> getSettlementList(@ParameterObject @Valid SettlementListRequest request) {
        return ResponseEntity.ok(settlementAdminService.getList(request));
    }

    @Operation(summary = "정산 상세 조회 (관리자)",
            description = "정산 ID로 공연·회차·정산 대상 회원(창작자)·금액 산출 근거(총 성공/취소금액·수수료율·최종금액)· " +
                    "PG(이니시스 지급요청) 참조 ID까지 모든 데이터를 조회합니다.",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = SettlementDetailResponse.class)))
    @GetMapping("/settlement/{id}")
    public ResponseEntity<SettlementDetailResponse> getSettlementDetail(
            @Parameter(description = "정산 ID", required = true, example = "1")
            @PathVariable Long id) {
        return ResponseEntity.ok(settlementAdminService.getDetail(id));
    }

    @Operation(summary = "정산 상세 - PG사 정산요청 (관리자)",
            description = """
                    정산 상세 화면에서 버튼을 눌러 KG이니시스 지급요청을 접수하는 API입니다. 정산을 PROCESSING으로 바꾸고 지급요청 메시지를 적재한 뒤 정산 상세(PROCESSING)를 돌려줍니다. 실제 지급요청은 메시지 처리로 비동기로 나가며, 처리 결과는 정산 상세를 다시 조회해 확인합니다.

                    - **SB01·SB05(접수)** → REQUESTED(성공)
                    - **EH06(중복 접수)** → REQUESTED(성공). 같은 X-Request-ID로 이미 접수된 요청이 있다는 뜻이라 접수로 봅니다.
                    - **그 외 code(거절)·통신 오류** → 재시도 없이 FAILED(실패 — 이니시스 확인요망, `lastTransferError`에 사유). 통신 오류는 이니시스에 접수됐는지 알 수 없으므로 이니시스 송금결과를 확인한 뒤 재시도(POST /admin/settlement/{id}/transfer-retry)하거나 결과를 정정(PATCH /admin/settlement/{id}/transfer-result)합니다.

                    PENDING이 아닌 정산(PROCESSING·REQUESTED·FAILED)은 400입니다. 관리자 화면에서 지급요청 이후 상태는 진행중(PROCESSING)·성공(REQUESTED)·실패(FAILED) 셋 중 하나입니다.""",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "지급요청 접수 — 정산 상세(PROCESSING)",
            content = @Content(schema = @Schema(implementation = SettlementDetailResponse.class)))
    @ApiResponse(responseCode = "400", description = "PENDING이 아닌 정산이거나, 같은 정산에 동시에 들어온 요청 중 진 쪽")
    @PostMapping("/settlement/{id}/transfer-request")
    public ResponseEntity<SettlementDetailResponse> requestSettlementPgTransfer(
            @Parameter(description = "정산 ID", required = true, example = "1")
            @PathVariable Long id) {
        return ResponseEntity.ok(settlementAdminService.requestPgTransfer(id));
    }

    @Operation(summary = "정산 상세 - 지급요청 재시도 (관리자)",
            description = """
                    실패(FAILED)한 정산의 KG이니시스 지급요청을 다시 보냅니다. 시도마다 새 X-Request-ID로 나가며(이니시스 규격상 같은 값은 중복 접수로 막힘) `transferAttempt`가 1 늘어납니다. 처리 방식은 첫 지급요청과 같아 한 번만 시도하고, 실패하면 다시 FAILED가 됩니다.

                    새 X-Request-ID라 이니시스가 이전 요청과의 중복을 막아 주지 않습니다 — 이전 요청이 실제로 접수되지 않았는지 이니시스 송금결과로 먼저 확인하세요. 이미 접수돼 있었다면 재시도 대신 결과 정정(REQUESTED)을 씁니다.""",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "재시도 접수 — 정산 상세(PROCESSING)",
            content = @Content(schema = @Schema(implementation = SettlementDetailResponse.class)))
    @ApiResponse(responseCode = "400", description = "FAILED가 아닌 정산이거나, 같은 정산에 동시에 들어온 요청 중 진 쪽")
    @PostMapping("/settlement/{id}/transfer-retry")
    public ResponseEntity<SettlementDetailResponse> retrySettlementPgTransfer(
            @Parameter(description = "정산 ID", required = true, example = "1")
            @PathVariable Long id) {
        return ResponseEntity.ok(settlementAdminService.retryPgTransfer(id));
    }

    @Operation(summary = "정산 상세 - 지급요청 결과 정정 (관리자)",
            description = """
                    KG이니시스 송금결과(기간 단위 조회)와 대조해 어긋난 정산의 지급요청 결과를 바로잡습니다. 예: 이니시스에서는 지급됐는데 FAILED로 남은 건 → REQUESTED, 접수된 것으로 남았지만 실제로는 지급되지 않은 건 → FAILED.

                    - 바꿀 수 있는 상태는 REQUESTED(성공)·FAILED(실패)뿐이고, 지급요청 전(PENDING)인 정산이나 이미 같은 상태인 정산은 400입니다.
                    - 같은 시도의 지급요청 inbox 이벤트도 함께 바뀝니다(REQUESTED → DONE, FAILED → FAILED). 사유는 정산 `lastTransferError`와 inbox 실패 사유에 남습니다.
                    - 진행중(PROCESSING)인 정산을 바꾸면, 뒤늦게 처리되는 지급요청 메시지는 이니시스를 부르지 않고 끝납니다.""",
            security = @SecurityRequirement(name = "bearerAuth"))
    @ApiResponse(responseCode = "200", description = "정정 완료 — 정산 상세",
            content = @Content(schema = @Schema(implementation = SettlementDetailResponse.class)))
    @ApiResponse(responseCode = "400", description = "허용되지 않는 상태 변경이거나, 같은 정산에 동시에 들어온 요청 중 진 쪽")
    @PatchMapping("/settlement/{id}/transfer-result")
    public ResponseEntity<SettlementDetailResponse> overrideSettlementTransferResult(
            @Parameter(description = "정산 ID", required = true, example = "1")
            @PathVariable Long id,
            @Valid @org.springframework.web.bind.annotation.RequestBody SettlementTransferResultUpdateRequest request) {
        return ResponseEntity.ok(settlementAdminService.overrideTransferResult(id, request));
    }

}
