package com.yeogong.demo.holiday;

import com.fasterxml.jackson.dataformat.xml.XmlMapper;
import com.yeogong.demo.holiday.dto.HolidayApiResponse;
import com.yeogong.demo.holiday.dto.HolidayItem;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 공공데이터포털 특일 정보 API(SpcdeInfoService/getRestDeInfo)로 연 단위 법정공휴일을 조회한다.
 * 순수 조회만 담당하고 결과를 들고 있지 않는다 — 적재는 {@link HolidaySyncScheduler}/{@link HolidaySyncService},
 * 조회 경로의 L1 캐시는 {@link PublicHolidayCalendar}가 맡는다.
 *
 * <p>{@code serviceKey}는 공공데이터포털이 발급하는 인코딩된(URL-encoded) 값을 그대로 쓴다 —
 * {@link UriComponentsBuilder#build(boolean)}에 {@code true}를 넘겨 UriComponentsBuilder 자체의
 * 추가 인코딩은 건너뛰지만, 그 결과 String을 {@code RestTemplate#getForEntity(String, Class)}에
 * 그대로 넘기면 RestTemplate이 내부 {@code UriTemplateHandler}로 문자열을 다시 파싱·인코딩해버려
 * 결국 이중 인코딩된다 — 그래서 {@link URI#create(String)}로 감싸 URI 오버로드
 * ({@code getForEntity(URI, Class)})를 호출해 템플릿 처리 자체를 건너뛴다. 이미 인코딩된 키를
 * 다시 인코딩하면 인증 실패로 이어지는 게 공공데이터포털 API의 흔한 함정이다.</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class HolidayApiClient {

    private static final int NUM_OF_ROWS = 100;

    private final RestTemplate restTemplate;
    private final XmlMapper xmlMapper = XmlMapper.builder().build();

    @Value("${holiday.base-url}")
    private String baseUrl;

    @Value("${holiday.service-key}")
    private String serviceKey;

    /**
     * 요청 연도(solYear)의 법정공휴일만 날짜 → 공휴일명으로 돌려준다(isHoliday=N 항목은 제외).
     * solMonth를 생략하면 그 해 전체가 내려온다. 아직 공표되지 않은 해는 빈 Map이다.
     */
    public Map<LocalDate, String> fetchHolidays(int year) {
        String url = UriComponentsBuilder.fromUriString(baseUrl)
                .queryParam("serviceKey", serviceKey)
                .queryParam("solYear", year)
                .queryParam("numOfRows", NUM_OF_ROWS)
                .queryParam("_type", "xml")
                .build(true)
                .toUriString();

        try {
            ResponseEntity<byte[]> responseEntity = restTemplate.getForEntity(URI.create(url), byte[].class);
            String xml = new String(responseEntity.getBody(), StandardCharsets.UTF_8);
            HolidayApiResponse response = xmlMapper.readValue(xml, HolidayApiResponse.class);
            return response.getItemsOrEmpty().stream()
                    .filter(HolidayItem::isHoliday)
                    .collect(Collectors.toMap(HolidayItem::toLocalDate, HolidayItem::getDateName, (first, duplicate) -> first));
        } catch (Exception e) {
            log.error("[HolidayApiClient] 공휴일 조회 API 호출 실패 — year={}, error={}", year, e.getMessage());
            throw new IllegalStateException("공휴일 조회 API 호출 실패: " + year, e);
        }
    }
}
