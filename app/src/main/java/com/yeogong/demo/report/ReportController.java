package com.yeogong.demo.report;

import com.yeogong.demo.report.dto.ReportCreateRequest;
import com.yeogong.demo.report.service.ReportService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Report", description = "공연 신고 API (로그인 회원만 가능)")
@SecurityRequirement(name = "bearerAuth")
@RestController
@RequiredArgsConstructor
@RequestMapping("/report")
public class ReportController {

    private final ReportService reportService;

    @Operation(summary = "공연 신고 생성",
            description = "창작자가 직접 등록한 공연(KOPIS 연동이 아닌 공연)에 대해 신고를 등록합니다. " +
                    "KOPIS 연동 공연을 신고 대상으로 지정하면 400으로 거부됩니다. " +
                    "신고자당 하루 5건으로 제한되며, 초과 시 429로 거부됩니다.")
    @ApiResponse(responseCode = "200", description = "등록 성공")
    @ApiResponse(responseCode = "429", description = "신고 횟수 제한 초과")
    @PostMapping
    public ResponseEntity<Void> create(@Valid @RequestBody ReportCreateRequest request) {
        reportService.create(request);
        return ResponseEntity.ok().build();
    }
}
