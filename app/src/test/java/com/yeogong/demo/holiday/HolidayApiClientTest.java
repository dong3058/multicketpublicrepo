package com.yeogong.demo.holiday;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("HolidayApiClient — 공공데이터포털 특일 정보 API 응답 파싱")
class HolidayApiClientTest {

    private static final String RESPONSE_XML = """
            <response>
              <header>
                <resultCode>00</resultCode>
                <resultMsg>NORMAL SERVICE.</resultMsg>
              </header>
              <body>
                <items>
                  <item>
                    <dateKind>01</dateKind>
                    <dateName>어린이날</dateName>
                    <isHoliday>Y</isHoliday>
                    <locdate>20260505</locdate>
                    <seq>1</seq>
                  </item>
                  <item>
                    <dateKind>01</dateKind>
                    <dateName>부처님오신날</dateName>
                    <isHoliday>Y</isHoliday>
                    <locdate>20260524</locdate>
                    <seq>1</seq>
                  </item>
                  <item>
                    <dateKind>02</dateKind>
                    <dateName>임시공휴일 아님(참고용)</dateName>
                    <isHoliday>N</isHoliday>
                    <locdate>20260515</locdate>
                    <seq>1</seq>
                  </item>
                </items>
                <numOfRows>50</numOfRows>
                <pageNo>1</pageNo>
                <totalCount>3</totalCount>
              </body>
            </response>
            """;

    private static final String EMPTY_RESPONSE_XML = """
            <response>
              <header>
                <resultCode>00</resultCode>
                <resultMsg>NORMAL SERVICE.</resultMsg>
              </header>
              <body>
                <items></items>
                <numOfRows>50</numOfRows>
                <pageNo>1</pageNo>
                <totalCount>0</totalCount>
              </body>
            </response>
            """;

    @Mock
    private org.springframework.web.client.RestTemplate restTemplate;

    @InjectMocks
    private HolidayApiClient holidayApiClient;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(holidayApiClient, "baseUrl",
                "https://apis.data.go.kr/B090041/openapi/service/SpcdeInfoService/getRestDeInfo");
        ReflectionTestUtils.setField(holidayApiClient, "serviceKey", "test-key");
    }

    @Test
    @DisplayName("isHoliday=Y인 항목만 날짜 → 공휴일명으로 파싱하고, N인 항목은 제외한다")
    void parsesOnlyHolidayFlaggedItems() {
        when(restTemplate.getForEntity(any(URI.class), org.mockito.ArgumentMatchers.eq(byte[].class)))
                .thenReturn(ResponseEntity.ok(RESPONSE_XML.getBytes(StandardCharsets.UTF_8)));

        Map<LocalDate, String> result = holidayApiClient.fetchHolidays(2026);

        assertThat(result).containsOnlyKeys(LocalDate.of(2026, 5, 5), LocalDate.of(2026, 5, 24));
        assertThat(result.get(LocalDate.of(2026, 5, 5))).isEqualTo("어린이날");
    }

    @Test
    @DisplayName("공휴일이 없으면(빈 items) 빈 Map을 반환한다")
    void emptyItems_returnsEmptyMap() {
        when(restTemplate.getForEntity(any(URI.class), org.mockito.ArgumentMatchers.eq(byte[].class)))
                .thenReturn(ResponseEntity.ok(EMPTY_RESPONSE_XML.getBytes(StandardCharsets.UTF_8)));

        assertThat(holidayApiClient.fetchHolidays(2027)).isEmpty();
    }

    @Test
    @DisplayName("API 호출 자체가 실패하면 빈 결과로 오인되지 않도록 예외를 던진다")
    void apiCallFails_throws() {
        when(restTemplate.getForEntity(any(URI.class), org.mockito.ArgumentMatchers.eq(byte[].class)))
                .thenThrow(new RuntimeException("network error"));

        assertThatThrownBy(() -> holidayApiClient.fetchHolidays(2026))
                .isInstanceOf(IllegalStateException.class);
    }
}
