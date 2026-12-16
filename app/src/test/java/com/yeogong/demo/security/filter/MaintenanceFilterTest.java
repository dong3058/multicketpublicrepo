package com.yeogong.demo.security.filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.userlog.domain.DeviceType;
import com.yeogong.demo.notice.service.MaintenanceCacheService;
import com.yeogong.demo.notice.service.MaintenanceCacheService.ActiveMaintenance;
import com.yeogong.demo.security.service.DeviceTypeResolver;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.LocalDateTime;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * MaintenanceFilter 단위 테스트 — task.md 9번.
 *
 * <p>{@link MaintenanceCacheService}/{@link DeviceTypeResolver}를 mock으로 대체한다({@code RateLimitFilterTest}가
 * {@code ProxyManager}를 mock하는 것과 같은 방식) — 필터 자체의 분기 로직(예외 경로 → 로컬 캐시 조회 →
 * 차단/통과)만 검증하면 되고, 캐시의 최초 조회·재사용·무효화는 MaintenanceCacheServiceTest가 별도로 검증한다.</p>
 */
@ExtendWith(MockitoExtension.class)
class MaintenanceFilterTest {

    @Mock private MaintenanceCacheService maintenanceCacheService;
    @Mock private DeviceTypeResolver deviceTypeResolver;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private MaintenanceFilter filter;
    private FilterChain chain;

    @BeforeEach
    void setUp() {
        filter = new MaintenanceFilter(maintenanceCacheService, deviceTypeResolver, objectMapper);
        chain = mock(FilterChain.class);
    }

    // ════════════════════════════════════════════════════════════════════
    //  예외 경로
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("예외 경로 — /admin/**, 로그인 관련 경로")
    class ExemptPathTests {

        @Test
        @DisplayName("/admin/** 경로는 점검 조회 없이 그대로 통과한다")
        void adminPath_bypassesEntirely() throws Exception {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/admin/notice");
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter.doFilter(request, response, chain);

            verify(chain, times(1)).doFilter(request, response);
            verifyNoInteractions(maintenanceCacheService, deviceTypeResolver);
        }

        @Test
        @DisplayName("로그인 경로(/api/v1/member/request/login)는 그대로 통과한다")
        void loginPath_bypassesEntirely() throws Exception {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/member/request/login");
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter.doFilter(request, response, chain);

            verify(chain, times(1)).doFilter(request, response);
            verifyNoInteractions(maintenanceCacheService, deviceTypeResolver);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  점검 중 — 차단
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("점검 중 — 차단")
    class BlockTests {

        @Test
        @DisplayName("ALL 대상 점검이 있으면 플랫폼과 무관하게 즉시 503으로 차단한다")
        void allTargetActive_blocksRegardlessOfPlatform() throws Exception {
            when(maintenanceCacheService.getActiveMaintenance(DeviceType.ALL))
                    .thenReturn(Optional.of(new ActiveMaintenance("전체 점검 중", LocalDateTime.now().plusHours(1))));
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/performances");
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter.doFilter(request, response, chain);

            verifyNoInteractions(chain);
            assertThat(response.getStatus()).isEqualTo(503);
            assertThat(response.getContentAsString()).contains("전체 점검 중");
            verifyNoInteractions(deviceTypeResolver);
        }

        @Test
        @DisplayName("ANDROID로 판별되고 ANDROID 대상 점검이 있으면 차단한다")
        void androidPlatform_androidMaintenanceActive_blocks() throws Exception {
            when(maintenanceCacheService.getActiveMaintenance(DeviceType.ALL)).thenReturn(Optional.empty());
            when(deviceTypeResolver.resolve(any())).thenReturn(DeviceType.ANDROID);
            when(maintenanceCacheService.getActiveMaintenance(DeviceType.ANDROID))
                    .thenReturn(Optional.of(new ActiveMaintenance("안드로이드 점검 중", LocalDateTime.now().plusHours(1))));
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/performances");
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter.doFilter(request, response, chain);

            verifyNoInteractions(chain);
            assertThat(response.getStatus()).isEqualTo(503);
            assertThat(response.getContentAsString()).contains("안드로이드 점검 중");
        }

        @Test
        @DisplayName("점검 내용이 비어 있으면 기본 문구로 차단한다")
        void blankDescription_usesDefaultMessage() throws Exception {
            when(maintenanceCacheService.getActiveMaintenance(DeviceType.ALL))
                    .thenReturn(Optional.of(new ActiveMaintenance(null, LocalDateTime.now().plusHours(1))));
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/performances");
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter.doFilter(request, response, chain);

            assertThat(response.getStatus()).isEqualTo(503);
            assertThat(response.getContentAsString()).contains("현재 서비스 점검 중입니다.");
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  점검 없음 — 통과
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("점검 없음 — 통과")
    class PassThroughTests {

        @Test
        @DisplayName("IOS로 판별됐는데 IOS·ALL 대상 점검이 없으면 통과하고 ANDROID는 조회하지 않는다")
        void iosPlatform_noMaintenance_passesThrough() throws Exception {
            when(maintenanceCacheService.getActiveMaintenance(DeviceType.ALL)).thenReturn(Optional.empty());
            when(deviceTypeResolver.resolve(any())).thenReturn(DeviceType.IOS);
            when(maintenanceCacheService.getActiveMaintenance(DeviceType.IOS)).thenReturn(Optional.empty());
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/performances");
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter.doFilter(request, response, chain);

            verify(chain, times(1)).doFilter(request, response);
            verify(maintenanceCacheService, never()).getActiveMaintenance(DeviceType.ANDROID);
        }

        @Test
        @DisplayName("WEB으로 판별되면 ALL만 확인하고(플랫폼별 점검은 조회하지 않고) 통과한다")
        void webPlatform_onlyChecksAll_passesThrough() throws Exception {
            when(maintenanceCacheService.getActiveMaintenance(DeviceType.ALL)).thenReturn(Optional.empty());
            when(deviceTypeResolver.resolve(any())).thenReturn(DeviceType.WEB);
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/performances");
            MockHttpServletResponse response = new MockHttpServletResponse();

            filter.doFilter(request, response, chain);

            verify(chain, times(1)).doFilter(request, response);
            verify(maintenanceCacheService, never()).getActiveMaintenance(DeviceType.IOS);
            verify(maintenanceCacheService, never()).getActiveMaintenance(DeviceType.ANDROID);
        }
    }
}
