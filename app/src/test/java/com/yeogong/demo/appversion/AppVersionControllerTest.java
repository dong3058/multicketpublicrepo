package com.yeogong.demo.appversion;

import com.yeogong.demo.appversion.AppPlatform;
import com.yeogong.demo.appversion.controller.AppVersionController;
import com.yeogong.demo.appversion.dto.AppVersionResponse;
import com.yeogong.demo.appversion.service.AppVersionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AppVersionControllerTest {

    @Mock private AppVersionService appVersionService;

    @InjectMocks private AppVersionController appVersionController;

    @Test
    @DisplayName("platform을 그대로 서비스에 위임하고 결과를 200으로 반환한다")
    void getCurrentVersion_delegatesAndReturns200() {
        AppVersionResponse response = AppVersionResponse.from(
                new AppVersion(AppPlatform.IOS, 1, 4, 0, java.time.LocalDate.now(), "버그 수정"));
        when(appVersionService.getCurrentVersion(AppPlatform.IOS)).thenReturn(response);

        ResponseEntity<AppVersionResponse> result = appVersionController.getCurrentVersion(AppPlatform.IOS);

        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).isEqualTo(response);
        verify(appVersionService).getCurrentVersion(AppPlatform.IOS);
    }
}
