package com.yeogong.demo.notice.controller;

import com.yeogong.demo.notice.NoticeType;
import com.yeogong.demo.notice.dto.NoticePublicListRequest;
import com.yeogong.demo.notice.dto.NoticePublicListResponse;
import com.yeogong.demo.notice.dto.NoticeResponse;
import com.yeogong.demo.notice.service.NoticeService;
import com.yeogong.demo.payment.policy.RefundPolicyResponse;
import com.yeogong.demo.security.service.DeviceTypeResolver;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springdoc.core.annotations.ParameterObject;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@Tag(name = "Notice", description = "공고 조회 API")
@RestController
@RequiredArgsConstructor
@RequestMapping("/notice")
public class NoticeController {

    private final NoticeService noticeService;
    private final DeviceTypeResolver deviceTypeResolver;

    @Operation(
            summary = "최신 공고 조회",
            description = """
                    두 가지 방식으로 최신 공고를 반환합니다.

                    **취소 환불 규정 조회** (`performanceId` 전달)
                    - 해당 공연의 price를 조회하여 무료(0원·null) → `CANCEL_REFUND_FREE`,
                      유료 → `CANCEL_REFUND_PAID` 타입의 최신 공고를 반환합니다.

                    **정산 방법 안내 조회** (`type=SETTLEMENT_GUIDE` 전달)
                    - CREATOR 이상 권한 필요. 최신 정산 방법 안내를 반환합니다.
                    """,
            security = @SecurityRequirement(name = "bearerAuth")
    )
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = NoticeResponse.class)))
    @GetMapping
    public ResponseEntity<NoticeResponse> getLatestNotice(
            @Parameter(description = "공연 ID (취소 환불 규정 조회 시 전달)", example = "1")
            @RequestParam(required = false) Long performanceId,
            @Parameter(description = "공고 타입 (SETTLEMENT_GUIDE 조회 시 전달)")
            @RequestParam(required = false) NoticeType type) {
        return ResponseEntity.ok(noticeService.getLatestNotice(performanceId, type));
    }

    // task.md(공지 관련 추가 지시 6번) — 일반 화면(공지사항 게시판 등)용 커서 목록 조회. 관리자 목록
    // (`GET /admin/notice`, 작성자 정보 포함)과 폴링 조회(`GET /notice/urgent`, 만료 안 된 것만 1건)
    // 둘 다와 분리된 별도 공개 API다.
    @Operation(
            summary = "공고 목록 조회",
            description = """
                    일반 화면(공지사항 게시판 등)에서 쓰는 커서 기반 공고 목록 조회입니다. 관리자용
                    목록 조회(`GET /admin/notice`, 작성자 정보 포함)와는 별개의 공개 API이며,
                    만료(expireDate) 여부와 무관하게 전체 이력을 최신순으로 반환합니다 — 지난 공지도
                    다시 확인할 수 있는 아카이브 역할을 겸합니다.

                    cursorId는 직전 응답의 마지막 항목 ID를 그대로 전달하며, 첫 페이지는 0을 사용합니다.
                    """
    )
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = NoticePublicListResponse.class)))
    @GetMapping("/list")
    public ResponseEntity<NoticePublicListResponse> getPublicList(@ParameterObject @Valid NoticePublicListRequest request) {
        return ResponseEntity.ok(noticeService.getPublicList(request));
    }

    @Operation(
            summary = "긴급 공지 폴링 조회",
            description = """
                    클라이언트가 주기적으로(HTTP polling — long polling 아님) 호출해서 앱 업데이트나
                    서버 점검/장애 같은 긴급 공지가 떴는지 확인하는 용도입니다.

                    APP_UPDATE / URGENT / MAINTENANCE 타입 중 만료되지 않았고(expireDate가 현재 시각
                    이후) 요청자의 플랫폼이 targetPlatforms에 포함된(또는 ALL 대상인) 공고만 최신순으로
                    반환합니다(사용자 요청으로 "최신 1건"이 아니라 "만료 안 되고 내 플랫폼 대상인 전체"를
                    반환하도록 변경됨). 플랫폼은 User-Agent로 판별하며(`DeviceTypeResolver` —
                    `MaintenanceFilter`와 동일 로직), 별도 헤더나 파라미터를 보낼 필요가 없습니다.
                    해당하는 공지가 없으면 빈 배열을 200으로 반환합니다(에러 아님). 로그인 여부와
                    무관하게 호출 가능합니다 — 서버/인증 인프라 장애 상황에서도 조회할 수 있어야
                    하기 때문입니다.

                    Redis 캐시를 우선 조회하고(대부분의 폴링 요청이 여기서 끝남), 캐시 미스일 때만 DB를
                    조회합니다. 캐시는 플랫폼 구분 없이 "만료 안 된 것 전체"를 담고, 플랫폼 필터링은
                    매 요청마다 그 위에서 수행됩니다. 캐시는 관리자가 APP_UPDATE/URGENT/MAINTENANCE
                    공고를 등록/수정/삭제할 때 무효화되고, 앱 기동 시에도 DB의 활성 공지로 미리 채워집니다.

                    MAINTENANCE 타입 공고는 이 폴링 응답에 배너성으로 노출될 뿐이고, 실제 요청 차단은
                    별도의 `MaintenanceFilter`(모든 요청에 적용)가 담당합니다.
                    """
    )
    @ApiResponse(responseCode = "200", description = "조회 성공(해당하는 공지가 없으면 빈 배열)",
            content = @Content(schema = @Schema(implementation = NoticeResponse.class)))
    @GetMapping("/urgent")
    public ResponseEntity<List<NoticeResponse>> getUrgentNotice(HttpServletRequest request) {
        return ResponseEntity.ok(noticeService.getActiveUrgentNotices(deviceTypeResolver.resolve(request)));
    }

    // task.md 3번 — 환불 비율 조회 API 신설. 관람일까지 남은 일수에 따른 환불 비율을 코드 상수
    // (RefundPolicy) 그대로 반환한다 — 위 getLatestNotice(performanceId=...)가 반환하는 CANCEL_REFUND_PAID
    // 공지 문구에 자동으로 덧붙는 표와 같은 출처라 항상 일치한다.
    @Operation(
            summary = "환불 비율 정책 조회",
            description = """
                    관람일까지 남은 일수에 따른 환불 비율 표를 반환합니다. 실제 취소 시 환불액을
                    계산하는 코드(Order.calculateRefundAmount)와 동일한 상수(RefundPolicy)를 그대로
                    노출하므로, 취소 화면에서 "지금 취소하면 몇 % 환불되는지"를 미리 안내하는 데
                    쓸 수 있습니다. 로그인 여부와 무관하게 조회 가능합니다.
                    """
    )
    @ApiResponse(responseCode = "200", description = "조회 성공",
            content = @Content(schema = @Schema(implementation = RefundPolicyResponse.class)))
    @GetMapping("/refund-policy")
    public ResponseEntity<RefundPolicyResponse> getRefundPolicy() {
        return ResponseEntity.ok(noticeService.getRefundPolicy());
    }
}
