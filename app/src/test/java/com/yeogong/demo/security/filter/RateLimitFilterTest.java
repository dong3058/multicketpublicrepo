package com.yeogong.demo.security.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.security.dtos.CustomUserDetail;
import io.github.bucket4j.distributed.BucketProxy;
import io.github.bucket4j.distributed.proxy.ProxyManager;
import io.github.bucket4j.distributed.proxy.RemoteBucketBuilder;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * RateLimitFilter 단위 테스트.
 *
 * <p>Bucket4j의 {@code ProxyManager}/{@code Bucket}은 인터페이스라 Redis 없이도 Mockito로
 * 직접 목킹할 수 있다 — {@code tryConsume} 반환값만 제어하면 실제 분산 버킷 없이 필터의
 * 분기 로직(정책 매칭 → 식별자 결정 → consume → 통과/차단)을 그대로 검증할 수 있다.</p>
 *
 * <p>매칭되는 경로 예시로 {@code GET /creator/dashboard/*}(CREATOR_DASHBOARD)를 쓴다 — 현재
 * {@link RateLimitPolicy}에 등록된 경로가 creator 통계쿼리 3개뿐이라서다(RateLimitPolicyTest 참고).</p>
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class RateLimitFilterTest {

    @Mock private ProxyManager<String> proxyManager;
    @Mock private RemoteBucketBuilder<String> bucketBuilder;
    @Mock private BucketProxy bucket;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private RateLimitFilter filter;
    private FilterChain chain;

    @BeforeEach
    void setUp() {
        filter = new RateLimitFilter(proxyManager, objectMapper);
        chain = mock(FilterChain.class);

        when(proxyManager.builder()).thenReturn(bucketBuilder);
        // build(K, Supplier<BucketConfiguration>) / build(K, BucketConfiguration) 오버로드가
        // any()만으로는 애매하므로 Supplier 쪽 타입을 명시해 특정한다.
        when(bucketBuilder.build(anyString(), any(Supplier.class))).thenReturn(bucket);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("정책에 없는 경로 — 버킷 조회 없이 그대로 통과")
    void unmatchedPath_passesThroughWithoutBucketLookup() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/creator/list/0");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verify(chain, times(1)).doFilter(request, response);
        verifyNoInteractions(proxyManager);
    }

    @Test
    @DisplayName("정책에 있는 경로 + 토큰 충분 — 체인 통과, 429 없음")
    void matchedPath_withinLimit_passesThrough() throws Exception {
        when(bucket.tryConsume(1)).thenReturn(true);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/creator/dashboard/5");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verify(chain, times(1)).doFilter(request, response);
        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    @DisplayName("정책에 있는 경로 + 토큰 소진 — 429 응답, 체인 미진행")
    void matchedPath_exceedsLimit_returns429_blocksChain() throws Exception {
        when(bucket.tryConsume(1)).thenReturn(false);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/creator/dashboard/5");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verifyNoInteractions(chain);
        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getContentAsString()).contains("요청이 너무 많습니다");
    }

    @Test
    @DisplayName("인증된 요청 — 버킷 키에 회원 ID 사용")
    void authenticatedRequest_usesMemberIdAsBucketKey() throws Exception {
        when(bucket.tryConsume(1)).thenReturn(true);
        Member member = mock(Member.class);
        when(member.getId()).thenReturn(42L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(new CustomUserDetail(member), null, List.of()));

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/creator/dashboard/5");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        verify(bucketBuilder).build(keyCaptor.capture(), any(Supplier.class));
        assertThat(keyCaptor.getValue()).contains("member:42");
    }

    @Test
    @DisplayName("비인증 요청 — 버킷 키에 클라이언트 IP 사용")
    void anonymousRequest_usesIpAsBucketKey() throws Exception {
        when(bucket.tryConsume(1)).thenReturn(true);
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/creator/dashboard/5");
        request.setRemoteAddr("203.0.113.7");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        verify(bucketBuilder).build(keyCaptor.capture(), any(Supplier.class));
        assertThat(keyCaptor.getValue()).contains("ip:203.0.113.7");
    }

    @Test
    @DisplayName("creator CSV 내보내기 경로도 정책 매칭되어 버킷을 사용한다 (요약 정책과 안 겹침)")
    void creatorCsvExportPath_isRateLimited() throws Exception {
        when(bucket.tryConsume(1)).thenReturn(true);
        MockHttpServletRequest request =
                new MockHttpServletRequest("GET", "/api/v1/creator/reservations/export/5/10");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        verify(proxyManager, times(1)).builder();
        verify(chain, times(1)).doFilter(request, response);
    }

    @Test
    @DisplayName("TICKET_PURCHASE(global) — 인증된 회원 요청도 식별자별로 버킷을 나누지 않는다")
    void ticketPurchase_globalPolicy_doesNotKeyByMemberIdentity() throws Exception {
        when(bucket.tryConsume(1)).thenReturn(true);
        Member member = mock(Member.class);
        when(member.getId()).thenReturn(42L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(new CustomUserDetail(member), null, List.of()));

        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/ticket/purchase");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, chain);

        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        verify(bucketBuilder).build(keyCaptor.capture(), any(Supplier.class));
        assertThat(keyCaptor.getValue()).doesNotContain("member:42").endsWith(":global");
    }

    @Test
    @DisplayName("TICKET_PURCHASE(global) — 인증 요청과 비인증 요청이 같은 버킷 키를 공유한다")
    void ticketPurchase_globalPolicy_sameKeyRegardlessOfIdentity() throws Exception {
        when(bucket.tryConsume(1)).thenReturn(true);

        // 비인증 요청
        MockHttpServletRequest anonRequest = new MockHttpServletRequest("POST", "/api/v1/ticket/purchase");
        anonRequest.setRemoteAddr("203.0.113.7");
        filter.doFilter(anonRequest, new MockHttpServletResponse(), chain);

        // 인증된 요청(다른 회원)
        Member member = mock(Member.class);
        when(member.getId()).thenReturn(7L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(new CustomUserDetail(member), null, List.of()));
        MockHttpServletRequest authRequest = new MockHttpServletRequest("POST", "/api/v1/ticket/purchase");
        filter.doFilter(authRequest, new MockHttpServletResponse(), chain);

        ArgumentCaptor<String> keyCaptor = ArgumentCaptor.forClass(String.class);
        verify(bucketBuilder, times(2)).build(keyCaptor.capture(), any(Supplier.class));
        List<String> keys = keyCaptor.getAllValues();
        assertThat(keys.get(0)).isEqualTo(keys.get(1));
    }
}
