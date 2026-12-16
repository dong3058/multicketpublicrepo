package com.yeogong.demo.security.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.security.dtos.CustomUserDetail;
import com.yeogong.demo.util.ApiResponseUtil;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.BucketConfiguration;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 회원별(+ 인증 안 된 요청은 IP별) · 경로별로 Bucket4j 분산 버킷을 적용하는 필터.
 * {@link RateLimitPolicy#isGlobal()}인 정책은 식별자 구분 없이 전체 유저가 버킷 하나를 공유한다.
 *
 * <p>{@link JwtAuthFilter} 뒤에 배치해야 한다 — {@link SecurityContextHolder}에 인증 정보가
 * 채워진 상태에서 실제 회원 ID를 키로 쓸 수 있어야 하기 때문이다. {@link RateLimitPolicy}에
 * 등록되지 않은 경로는 그대로 통과시킨다(옵트인 방식).</p>
 *
 * <p>SecurityConfig의 다른 커스텀 필터들과 동일하게, Spring 빈이 아니라 생성자로 의존성을
 * 주입받아 {@code new}로 직접 등록한다.</p>
 */
@Slf4j
@RequiredArgsConstructor
public class RateLimitFilter extends OncePerRequestFilter {

    private static final AntPathMatcher PATH_MATCHER = new AntPathMatcher();
    private static final String KEY_PREFIX = "ratelimit:";

    private final ProxyManager<String> proxyManager;
    private final ObjectMapper objectMapper;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                     FilterChain filterChain) throws ServletException, IOException {

        Optional<RateLimitPolicy> matched = resolvePolicy(request);
        if (matched.isEmpty()) {
            filterChain.doFilter(request, response);
            return;
        }

        RateLimitPolicy policy = matched.get();
        // global 정책은 식별자를 섞지 않는다 — 회원/IP 구분 없이 전체 유저가 버킷 하나를 공유한다.
        String identity = policy.isGlobal() ? "global" : resolveIdentity(request);
        String bucketKey = KEY_PREFIX + policy.name() + ":" + identity;

        Bucket bucket = proxyManager.builder().build(bucketKey, configSupplier(policy));

        if (!bucket.tryConsume(1)) {
            log.warn("[RateLimit] 제한 초과 — policy={}, identity={}, path={}",
                    policy.name(), identity, request.getRequestURI());
            sendTooManyRequests(response);
            return;
        }

        filterChain.doFilter(request, response);
    }

    /** 등록된 정책 중 method + AntPath 패턴이 일치하는 첫 번째 정책을 찾는다. */
    private Optional<RateLimitPolicy> resolvePolicy(HttpServletRequest request) {
        String path = request.getRequestURI();
        String method = request.getMethod();
        return Arrays.stream(RateLimitPolicy.values())
                .filter(p -> p.getMethod() == null || p.getMethod().equalsIgnoreCase(method))
                .filter(p -> PATH_MATCHER.match(p.getPathPattern(), path))
                .findFirst();
    }

    /** 인증된 요청은 회원 ID, 아니면(비로그인·토큰 없는 자유경로) 클라이언트 IP를 키로 쓴다. */
    private String resolveIdentity(HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof CustomUserDetail userDetail) {
            return "member:" + userDetail.getMember().getId();
        }
        return "ip:" + request.getRemoteAddr();
    }

    private Supplier<BucketConfiguration> configSupplier(RateLimitPolicy policy) {
        return () -> BucketConfiguration.builder()
                .addLimit(Bandwidth.builder()
                        .capacity(policy.getCapacity())
                        .refillGreedy(policy.getCapacity(), Duration.ofSeconds(policy.getRefillPeriodSeconds()))
                        .build())
                .build();
    }

    private void sendTooManyRequests(HttpServletResponse response) throws IOException {
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getWriter(),
                ApiResponseUtil.FailApiResponse("요청이 너무 많습니다. 잠시 후 다시 시도해주세요."));
    }
}
