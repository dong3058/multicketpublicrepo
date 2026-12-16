package com.yeogong.demo.share.controller;

import com.yeogong.demo.exception.ResourceNotFoundException;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.service.PerformanceService;
import com.yeogong.demo.share.ShareVendorNames;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 메신저(카카오톡 등) 공유 링크 미리보기 카드 — ApiVersionPathConfig에서 /api/v1 프리픽스 대상에서
 * 제외되고, 인증 없이 호출 가능하다(SecurityConfig.freePath, JwtAuthPathPolicy.FREE_PASS_PATH 참고).
 * 응답은 og:* 메타태그를 채운 정적 HTML이라 JSON을 반환하는 GlobalExceptionHandler를 타면 안 되므로,
 * 예외는 이 컨트롤러 안에서 전부 처리해 not-found/unavailable HTML로 변환한다.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class ShareController {

    private static final MediaType TEXT_HTML_UTF8 = MediaType.valueOf("text/html;charset=UTF-8");
    private static final DateTimeFormatter PERIOD_FORMAT = DateTimeFormatter.ofPattern("yyyy.MM.dd");
    private static final String DEFAULT_DESCRIPTION = "멀티켓에서 공연을 확인하세요";
    private static final int DESCRIPTION_MAX_LENGTH = 100;

    private final PerformanceService performanceService;
    private final SpringTemplateEngine templateEngine;

    @GetMapping("/p/{id}")
    public ResponseEntity<String> performanceSharePage(@PathVariable String id,
                                                        @RequestParam(name = "s", required = false) String source) {
        Long performanceId = parseId(id);
        if (performanceId == null) {
            return render(HttpStatus.NOT_FOUND, "share/not-found", new Context());
        }
        try {
            Performance performance = performanceService.getPerformanceForShare(performanceId);
            return render(HttpStatus.OK, "share/performance", buildPerformanceContext(performance, id, source));
        } catch (ResourceNotFoundException e) {
            return render(HttpStatus.NOT_FOUND, "share/not-found", new Context());
        } catch (Exception e) {
            log.error("공연 공유 페이지 렌더링 실패 — id={}", id, e);
            return render(HttpStatus.SERVICE_UNAVAILABLE, "share/unavailable", buildFallbackContext(id, source));
        }
    }

    private ResponseEntity<String> render(HttpStatus status, String template, Context context) {
        return ResponseEntity.status(status)
                .contentType(TEXT_HTML_UTF8)
                .body(templateEngine.process(template, context));
    }

    private Context buildPerformanceContext(Performance performance, String id, String source) {
        List<Vendor> vendors = vendors(performance.getTicketLinks());
        Context context = new Context();
        context.setVariable("id", id);
        context.setVariable("source", source == null ? "" : source);
        context.setVariable("title", performance.getTitle());
        context.setVariable("description", description(performance.getSynopsis()));
        context.setVariable("posterUrl", performance.getPosterUrl());
        context.setVariable("venue", blankToNull(performance.getVenue_name()));
        context.setVariable("period", period(performance));
        context.setVariable("vendors", vendors);
        context.setVariable("primaryLabel", vendors.isEmpty() ? "공연 보기" : "예매하기");
        return context;
    }

    private Context buildFallbackContext(String id, String source) {
        Context context = new Context();
        context.setVariable("id", id);
        context.setVariable("source", source == null ? "" : source);
        return context;
    }

    private Long parseId(String id) {
        try {
            return Long.parseLong(id);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String description(String synopsis) {
        if (synopsis == null || synopsis.isBlank()) return DEFAULT_DESCRIPTION;
        String trimmed = synopsis.strip();
        return trimmed.length() <= DESCRIPTION_MAX_LENGTH
                ? trimmed
                : trimmed.substring(0, DESCRIPTION_MAX_LENGTH) + "...";
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private String period(Performance performance) {
        if (Boolean.TRUE.equals(performance.getIsOpenRun())) return "오픈런";
        LocalDateTime start = performance.getStart_date();
        LocalDateTime end = performance.getEnd_date();
        if (start == null) return null;
        if (end == null || start.toLocalDate().equals(end.toLocalDate())) return start.format(PERIOD_FORMAT);
        return start.format(PERIOD_FORMAT) + " ~ " + end.format(PERIOD_FORMAT);
    }

    private List<Vendor> vendors(List<String> ticketLinks) {
        List<Vendor> vendors = new ArrayList<>();
        for (String url : ticketLinks) {
            vendors.add(new Vendor(ShareVendorNames.resolve(url), url));
        }
        return vendors;
    }

    public record Vendor(String name, String url) {
    }
}
