package com.yeogong.demo.admin;

import com.yeogong.demo.admin.dto.AdminUpdateSearchKeyword;
import com.yeogong.demo.admin.dto.KeywordStatusDto;
import com.yeogong.demo.admin.dto.KeywordType;
import com.yeogong.demo.admin.service.AdminService;
import com.yeogong.demo.inquiry.InquiryService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AdminKeywordControllerTest {

    @Mock  private AdminService adminService;
    @Mock  private InquiryService inquiryService;
    @InjectMocks private AdminController adminController;

    // ────────────────────────────────────────────────────────────────
    // POST /admin/keyword
    // ────────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("updateSearchKeyword")
    class UpdateSearchKeyword {

        @Test
        @DisplayName("정상 요청 시 200 OK와 활성 키워드 목록을 반환한다")
        void validRequest_returns200WithActiveKeywords() {
            AdminUpdateSearchKeyword request = buildRequest(
                    Map.of(KeywordType.GENRE, List.of("뮤지컬", "연극"))
            );
            Map<KeywordType, List<String>> serviceResult =
                    Map.of(KeywordType.GENRE, List.of("뮤지컬", "연극"));
            when(adminService.updateSearchKeyword(request)).thenReturn(serviceResult);

            ResponseEntity<Map<KeywordType, List<String>>> response =
                    adminController.updateSearchKeyword(request);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getBody()).isSameAs(serviceResult);
            verify(adminService).updateSearchKeyword(request);
        }

        @Test
        @DisplayName("응답 body에 서비스가 반환한 활성 키워드 목록이 그대로 담긴다")
        void responseBody_containsActiveKeywordsFromService() {
            AdminUpdateSearchKeyword request = buildRequest(
                    Map.of(KeywordType.GENRE, List.of("뮤지컬"))
            );
            when(adminService.updateSearchKeyword(request))
                    .thenReturn(Map.of(KeywordType.GENRE, List.of("뮤지컬")));

            ResponseEntity<Map<KeywordType, List<String>>> response =
                    adminController.updateSearchKeyword(request);

            assertThat(response.getBody().get(KeywordType.GENRE)).containsExactly("뮤지컬");
        }

        @Test
        @DisplayName("서비스로 요청 객체를 그대로 위임한다")
        void delegatesRequestToService() {
            AdminUpdateSearchKeyword request = buildRequest(
                    Map.of(KeywordType.FREE, List.of("추천"))
            );
            when(adminService.updateSearchKeyword(request))
                    .thenReturn(Map.of(KeywordType.FREE, List.of("추천")));

            adminController.updateSearchKeyword(request);

            verify(adminService, times(1)).updateSearchKeyword(request);
        }

        @Test
        @DisplayName("서비스가 RuntimeException을 던지면 컨트롤러 밖으로 전파된다")
        void serviceThrowsException_propagatesToCaller() {
            AdminUpdateSearchKeyword request = buildRequest(
                    Map.of(KeywordType.GENRE, List.of("없는장르"))
            );
            when(adminService.updateSearchKeyword(request))
                    .thenThrow(new RuntimeException("올바르지 못한 데이터가 존재합니다 GENRE-없는장르"));

            assertThatThrownBy(() -> adminController.updateSearchKeyword(request))
                    .isInstanceOf(RuntimeException.class)
                    .hasMessageContaining("GENRE")
                    .hasMessageContaining("없는장르");
        }

        @Test
        @DisplayName("빈 목록 요청 시 서비스 반환값(빈 리스트)이 응답 body에 담긴다")
        void emptyKeywordList_returnsEmptyActiveList() {
            AdminUpdateSearchKeyword request = buildRequest(
                    Map.of(KeywordType.GENRE, List.of())
            );
            when(adminService.updateSearchKeyword(request))
                    .thenReturn(Map.of(KeywordType.GENRE, List.of()));

            ResponseEntity<Map<KeywordType, List<String>>> response =
                    adminController.updateSearchKeyword(request);

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getBody().get(KeywordType.GENRE)).isEmpty();
        }

        @Test
        @DisplayName("여러 KeywordType 응답이 body에 모두 포함된다")
        void multipleTypes_allPresentInResponseBody() {
            AdminUpdateSearchKeyword request = buildRequest(Map.of(
                    KeywordType.GENRE, List.of("뮤지컬"),
                    KeywordType.FREE,  List.of("추천")
            ));
            Map<KeywordType, List<String>> serviceResult = Map.of(
                    KeywordType.GENRE, List.of("뮤지컬"),
                    KeywordType.FREE,  List.of("추천")
            );
            when(adminService.updateSearchKeyword(request)).thenReturn(serviceResult);

            ResponseEntity<Map<KeywordType, List<String>>> response =
                    adminController.updateSearchKeyword(request);

            assertThat(response.getBody()).containsKeys(KeywordType.GENRE, KeywordType.FREE);
            assertThat(response.getBody().get(KeywordType.GENRE)).containsExactly("뮤지컬");
            assertThat(response.getBody().get(KeywordType.FREE)).containsExactly("추천");
        }
    }

    // ────────────────────────────────────────────────────────────────
    // GET /admin/keyword
    // ────────────────────────────────────────────────────────────────
    @Nested
    @DisplayName("getSearchKeyword")
    class GetSearchKeyword {

        @Test
        @DisplayName("서비스 반환값을 그대로 200 OK body에 담아 반환한다")
        void returnsServiceResultWith200() {
            Map<KeywordType, KeywordStatusDto> serviceResult = Map.of(
                    KeywordType.GENRE, new KeywordStatusDto(
                            List.of("뮤지컬", "연극"),
                            List.of("학교공연")
                    ),
                    KeywordType.FREE, new KeywordStatusDto(
                            List.of("추천"),
                            List.of()
                    )
            );
            when(adminService.getKeyword()).thenReturn(serviceResult);

            ResponseEntity<Map<KeywordType, KeywordStatusDto>> response =
                    adminController.getSearchKeyword();

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getBody()).isSameAs(serviceResult);
        }

        @Test
        @DisplayName("GENRE 타입의 active·inactive 목록이 응답에 정확히 포함된다")
        void genreKeywords_activeAndInactivePresent() {
            KeywordStatusDto genreStatus = new KeywordStatusDto(
                    List.of("뮤지컬", "연극"),
                    List.of("실험창작극")
            );
            when(adminService.getKeyword()).thenReturn(
                    Map.of(KeywordType.GENRE, genreStatus)
            );

            ResponseEntity<Map<KeywordType, KeywordStatusDto>> response =
                    adminController.getSearchKeyword();

            KeywordStatusDto body = response.getBody().get(KeywordType.GENRE);
            assertThat(body.getActive()).containsExactly("뮤지컬", "연극");
            assertThat(body.getInactive()).containsExactly("실험창작극");
        }

        @Test
        @DisplayName("서비스가 빈 맵을 반환하면 빈 맵 응답을 반환한다")
        void emptyServiceResult_returnsEmptyBody() {
            when(adminService.getKeyword()).thenReturn(Map.of());

            ResponseEntity<Map<KeywordType, KeywordStatusDto>> response =
                    adminController.getSearchKeyword();

            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(response.getBody()).isEmpty();
        }

        @Test
        @DisplayName("서비스를 정확히 한 번 호출한다")
        void callsServiceExactlyOnce() {
            when(adminService.getKeyword()).thenReturn(Map.of());

            adminController.getSearchKeyword();

            verify(adminService, times(1)).getKeyword();
        }
    }

    // ────────────────────────────────────────────────────────────────
    // 헬퍼
    // ────────────────────────────────────────────────────────────────
    private AdminUpdateSearchKeyword buildRequest(Map<KeywordType, List<String>> keywords) {
        AdminUpdateSearchKeyword req = new AdminUpdateSearchKeyword();
        ReflectionTestUtils.setField(req, "keywords", keywords);
        return req;
    }
}
