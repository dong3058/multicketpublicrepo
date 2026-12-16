package com.yeogong.demo.security.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.notice.Notice;
import com.yeogong.demo.notice.service.MaintenanceCacheService;
import com.yeogong.demo.notice.service.MaintenanceCacheService.ActiveMaintenance;
import com.yeogong.demo.security.service.DeviceTypeResolver;
import com.yeogong.demo.util.ApiResponseUtil;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

/**
 * 점검(서비스 점검, MAINTENANCE 타입 {@link Notice}) 중인 플랫폼의 모든 요청을 즉시 차단하는 필터 —
 * task.md 9번.
 *
 * <p>요청의 플랫폼은 별도 클라이언트 헤더 계약이 없어(사용자 확인 결과) 로그인/토큰 발급 경로에서
 * 이미 쓰고 있는 {@link DeviceTypeResolver}(User-Agent를 실제 UA 파서로 판별, WEB/IOS/ANDROID)를
 * 그대로 재사용한다(task.md 추가 지시 2번) — WEB이면 ALL 대상 점검에만 걸린다. 관리자 콘솔
 * (/admin/**)과 로그인 관련 경로는 점검 중에도 관리자가 점검을 조기 종료하거나 재로그인할 수
 * 있어야 하므로 차단 대상에서 제외한다(사용자 확인 결과).</p>
 *
 * <p>점검 여부는 {@link MaintenanceCacheService}(로컬 캐시)로만 확인한다 — 플랫폼별 조회 결과를 최초 조회 시
 * DB에서 읽어 "점검 없음"까지 담아 두므로, 평상시 요청은 DB도 Redis도 거치지 않는다. 예전에는 Redis 키
 * ({@code maintenance:{OS}})를 먼저 보고 미스면 DB를 읽었는데, 점검이 없으면 키가 늘 비어 있어 모든 요청이
 * DB를 조회했다(k6 부하 테스트에서 DB 커넥션 고갈 원인으로 확인).</p>
 */
@Slf4j
@RequiredArgsConstructor
public class MaintenanceFilter extends OncePerRequestFilter {

    private static final AntPathMatcher PATH_MATCHER = new AntPathMatcher();

    private static final List<String> EXEMPT_PATTERNS = List.of(
            "/api/v1/admin/**",
            "/api/v1/member/request/login",
            "/api/v1/member/oauth2/login",
            "/api/v1/member/token/refresh",
            "/api/v1/oauth2/**",
            "/login/**"  // OAuth2 콜백(/login/oauth2/code/{registrationId}) — 각 provider 콘솔에 등록된 redirect_uri라 버저닝 대상 아님
    );

    private final MaintenanceCacheService maintenanceCacheService;
    private final DeviceTypeResolver deviceTypeResolver;
    private final ObjectMapper objectMapper;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                     FilterChain filterChain) throws ServletException, IOException {

        if (isExempt(request.getRequestURI())) {
            filterChain.doFilter(request, response);
            return;
        }

        Optional<ActiveMaintenance> blocked = findActiveBlock(request);
        if (blocked.isPresent()) {
            sendServiceUnavailable(response, blocked.get());
            return;
        }

        filterChain.doFilter(request, response);
    }

    private boolean isExempt(String path) {
        return EXEMPT_PATTERNS.stream().anyMatch(pattern -> PATH_MATCHER.match(pattern, path));
    }

    /** ALL 대상 점검을 항상 먼저 확인하고, 요청의 플랫폼이 IOS/ANDROID로 특정되면 그 대상 점검도 확인한다. */
    private Optional<ActiveMaintenance> findActiveBlock(HttpServletRequest request) {
        Optional<ActiveMaintenance> all = resolve(DeviceType.ALL);
        if (all.isPresent()) {
            return all;
        }

        DeviceType platform = deviceTypeResolver.resolve(request);
        if (platform == DeviceType.WEB) {
            return Optional.empty();
        }
        return resolve(platform);
    }

    private Optional<ActiveMaintenance> resolve(DeviceType targetOs) {
        return maintenanceCacheService.getActiveMaintenance(targetOs);
    }

    private void sendServiceUnavailable(HttpServletResponse response, ActiveMaintenance maintenance) throws IOException {
        log.info("[Maintenance] 점검 중인 요청 차단 — endDate={}", maintenance.endDate());
        response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(),
                ApiResponseUtil.FailApiResponse(
                        maintenance.description() != null ? maintenance.description() : "현재 서비스 점검 중입니다.",
                        maintenance.endDate()));
    }
}
