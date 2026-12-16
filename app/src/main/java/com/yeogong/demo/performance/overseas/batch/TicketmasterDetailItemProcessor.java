package com.yeogong.demo.performance.overseas.batch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.performance.overseas.domain.CountryCode;
import com.yeogong.demo.performance.overseas.domain.OverseaOriginDates;
import com.yeogong.demo.performance.overseas.domain.OverseaPerformance;
import com.yeogong.demo.performance.overseas.dto.TicketmasterEventDetail;
import com.yeogong.demo.performance.overseas.repository.OverseaPerformanceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.item.ItemProcessor;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;

@Slf4j
@RequiredArgsConstructor
public class TicketmasterDetailItemProcessor implements ItemProcessor<Long, OverseaPerformance> {

    private final RestTemplate restTemplate;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String apiKey;
    private final OverseaPerformanceRepository repository;
    // 상세 단계는 파티션 4개가 동시에 부르므로 공유 버킷으로 속도를 맞춘다.
    private final TicketmasterApiRateLimiter rateLimiter;

    @Override
    public OverseaPerformance process(Long id) throws Exception {
        OverseaPerformance performance = repository.findById(id)
                .orElseThrow(() -> new RuntimeException("OverseaPerformance not found: " + id));

        String url = UriComponentsBuilder.fromUriString(baseUrl + "/events/" + performance.getTicketmasterId())
                .queryParam("apikey", apiKey)
                .queryParam("locale", "en-us")
                .toUriString();

        try {
            rateLimiter.acquire();
            String json = restTemplate.getForObject(url, String.class);
            TicketmasterEventDetail detail = objectMapper.readValue(json, TicketmasterEventDetail.class);

            LocalDate startDate = parseToKstDate(detail.getStartDateTime());
            LocalDate endDate = parseToKstDate(detail.getEndDateTime());
            LocalDateTime salesStartDate = parseToKst(detail.getSalesStartDateTime());
            LocalDateTime salesEndDate = parseToKst(detail.getSalesEndDateTime());

            performance.updateDetail(
                    detail.getPleaseNote(),
                    detail.getPriceMin(),
                    detail.getPriceMax(),
                    detail.getPriceCurrency(),
                    detail.getCity(),
                    CountryCode.fromCode(detail.getCountryCode()),
                    detail.getVenueName(),
                    detail.getAddress(),
                    startDate,
                    endDate,
                    salesStartDate,
                    salesEndDate,
                    LocalDateTime.now()
            );
            performance.applyOrigin(OverseaOriginDates.from(detail), LocalDateTime.now());
        } catch (Exception e) {
            log.warn("Ticketmaster detail API failed for id: {}, error: {}", performance.getTicketmasterId(), e.getMessage());
        }

        return performance;
    }

    // sales.public.start/endDateTime은 UTC 기준 ISO-8601 instant 문자열("2024-01-01T10:00:00Z")로
    // 내려온다. dates.start/end의 localDate와 달리 타임존 변환이 필요해 Instant를 거쳐 파싱하는데,
    // PaymentWebhookService/PaymentService가 Instant→LocalDateTime 변환 시 쓰는 것과 같은 관례로
    // Asia/Seoul 벽시계 시각으로 변환한다 — 이 앱의 LocalDateTime.now()가 JVM
    // -Duser.timezone=Asia/Seoul(Dockerfile) 설정 때문에 항상 KST라서 같은 시간대 기준으로 맞춘다.
    private LocalDateTime parseToKst(String isoInstant) {
        if (isoInstant == null) return null;
        return LocalDateTime.ofInstant(Instant.parse(isoInstant), ZoneId.of("Asia/Seoul"));
    }

    // dates.start/end의 localDate는 공연장 현지 날짜라 KST 날짜와 다를 수 있다. 컬럼에 두 기준이 섞이지 않도록
    // dateTime(UTC instant)을 KST로 환산한 날짜만 저장하고, dateTime이 없으면 null로 둔다.
    private LocalDate parseToKstDate(String isoInstant) {
        LocalDateTime kst = parseToKst(isoInstant);
        return kst != null ? kst.toLocalDate() : null;
    }
}
