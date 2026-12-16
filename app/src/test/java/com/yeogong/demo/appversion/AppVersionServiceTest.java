package com.yeogong.demo.appversion;

import com.yeogong.demo.appversion.port.AppVersionPort;
import com.yeogong.demo.appversion.AppPlatform;
import com.yeogong.demo.appversion.AppVersion;
import com.yeogong.demo.appversion.SemVer;
import com.yeogong.demo.appversion.dto.AppVersionCreateRequest;
import com.yeogong.demo.appversion.dto.AppVersionResponse;
import com.yeogong.demo.appversion.service.AppVersionService;
import com.yeogong.demo.exception.AppVersionNotFoundException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AppVersionServiceTest {

    @Mock private AppVersionPort appVersionPort;

    @InjectMocks private AppVersionService appVersionService;

    // ════════════════════════════════════════════════════════════════════
    //  registerVersion
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("registerVersion — 버전 등록")
    class RegisterVersionTests {

        @Test
        @DisplayName("semver 형식이면 파싱해 major/minor/patch로 저장된다")
        void registerVersion_validSemver_savesParsedComponents() {
            AppVersionCreateRequest request = buildRequest(AppPlatform.IOS, "1.2.3", LocalDate.of(2026, 9, 1), "최초 출시");

            appVersionService.registerVersion(request);

            verify(appVersionPort).save(argThat(v ->
                    v.getPlatform() == AppPlatform.IOS
                    && v.getVersionMajor() == 1 && v.getVersionMinor() == 2 && v.getVersionPatch() == 3
                    && LocalDate.of(2026, 9, 1).equals(v.getAppliedDate())
                    && "최초 출시".equals(v.getUpdateNote())));
        }

        @Test
        @DisplayName("semver 형식이 아니면 IllegalArgumentException")
        void registerVersion_invalidFormat_throws() {
            AppVersionCreateRequest request = buildRequest(AppPlatform.IOS, "1.2", LocalDate.now(), null);

            assertThatThrownBy(() -> appVersionService.registerVersion(request))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        @DisplayName("같은 플랫폼에 이미 등록된 버전이면 IllegalArgumentException")
        void registerVersion_duplicateWithinPlatform_throws() {
            when(appVersionPort.existsByPlatformAndVersionMajorAndVersionMinorAndVersionPatch(
                    AppPlatform.IOS, 1, 2, 3)).thenReturn(true);
            AppVersionCreateRequest request = buildRequest(AppPlatform.IOS, "1.2.3", LocalDate.now(), null);

            assertThatThrownBy(() -> appVersionService.registerVersion(request))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("이미 등록된 버전입니다");
        }

        @Test
        @DisplayName("플랫폼이 다르면 같은 버전값이어도 중복으로 취급하지 않는다")
        void registerVersion_sameVersionDifferentPlatform_allowed() {
            when(appVersionPort.existsByPlatformAndVersionMajorAndVersionMinorAndVersionPatch(
                    AppPlatform.ANDROID, 1, 2, 3)).thenReturn(false);
            AppVersionCreateRequest request = buildRequest(AppPlatform.ANDROID, "1.2.3", LocalDate.now(), null);

            appVersionService.registerVersion(request);

            verify(appVersionPort).save(argThat(v -> v.getPlatform() == AppPlatform.ANDROID));
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  getCurrentVersion
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getCurrentVersion — 현재 버전 조회")
    class GetCurrentVersionTests {

        @Test
        @DisplayName("등록된 버전이 있으면 해당 플랫폼의 최신 버전을 반환한다")
        void getCurrentVersion_returnsLatest() {
            AppVersion version = new AppVersion(AppPlatform.ANDROID, 2, 0, 0, LocalDate.now(), "정식 출시");
            when(appVersionPort.findFirstByPlatformOrderByAppliedDateDescIdDesc(AppPlatform.ANDROID))
                    .thenReturn(Optional.of(version));

            AppVersionResponse result = appVersionService.getCurrentVersion(AppPlatform.ANDROID);

            assertThat(result.getPlatform()).isEqualTo(AppPlatform.ANDROID);
            assertThat(result.getVersion()).isEqualTo("2.0.0");
        }

        @Test
        @DisplayName("등록된 버전이 없으면 AppVersionNotFoundException이 발생한다")
        void getCurrentVersion_noneRegistered_throws() {
            when(appVersionPort.findFirstByPlatformOrderByAppliedDateDescIdDesc(AppPlatform.IOS))
                    .thenReturn(Optional.empty());

            assertThatThrownBy(() -> appVersionService.getCurrentVersion(AppPlatform.IOS))
                    .isInstanceOf(AppVersionNotFoundException.class)
                    .hasMessageContaining("등록된 버전이 없습니다");
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  getHistory
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("getHistory — 관리자 이력 조회")
    class GetHistoryTests {

        @Test
        @DisplayName("platform을 지정하면 해당 플랫폼 이력만 조회한다")
        void getHistory_withPlatform_delegatesToPlatformQuery() {
            AppVersion version = new AppVersion(AppPlatform.IOS, 1, 0, 0, LocalDate.now(), null);
            when(appVersionPort.findByPlatformOrderByAppliedDateDescIdDesc(AppPlatform.IOS))
                    .thenReturn(List.of(version));

            List<AppVersionResponse> result = appVersionService.getHistory(AppPlatform.IOS);

            assertThat(result).hasSize(1);
            assertThat(result.get(0).getPlatform()).isEqualTo(AppPlatform.IOS);
        }

        @Test
        @DisplayName("platform을 생략하면 전체 플랫폼 이력을 조회한다")
        void getHistory_withoutPlatform_returnsAll() {
            when(appVersionPort.findAllByOrderByAppliedDateDescIdDesc())
                    .thenReturn(List.of(
                            new AppVersion(AppPlatform.IOS, 1, 0, 0, LocalDate.now(), null),
                            new AppVersion(AppPlatform.ANDROID, 1, 0, 0, LocalDate.now(), null)));

            List<AppVersionResponse> result = appVersionService.getHistory(null);

            assertThat(result).hasSize(2);
        }
    }

    private AppVersionCreateRequest buildRequest(AppPlatform platform, String version, LocalDate appliedDate, String updateNote) {
        AppVersionCreateRequest request = new AppVersionCreateRequest();
        ReflectionTestUtils.setField(request, "platform", platform);
        ReflectionTestUtils.setField(request, "version", version);
        ReflectionTestUtils.setField(request, "appliedDate", appliedDate);
        ReflectionTestUtils.setField(request, "updateNote", updateNote);
        return request;
    }
}
