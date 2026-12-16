package com.yeogong.demo.performance.batch;

import com.fasterxml.jackson.dataformat.xml.XmlMapper;
import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreRepository;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.CrewInfo;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.CastStaff;
import com.yeogong.demo.performance.dto.KopisDetailItem;
import com.yeogong.demo.performance.dto.KopisDetailResponse;
import com.yeogong.demo.performance.repository.PerformanceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.batch.item.ItemProcessor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Slf4j
@RequiredArgsConstructor
public class KopisDetailItemProcessor implements ItemProcessor<Long, Performance> {

    private static final Pattern PRICE_PATTERN = Pattern.compile("([\\d,]+)원");
    private static final Pattern DIGIT_PATTERN = Pattern.compile("\\d+");
    private static final Pattern AGE_PATTERN = Pattern.compile("(?<!\\d)\\d{1,2}(?!\\d)");

    private final RestTemplate restTemplate;
    private final XmlMapper xmlMapper;
    private final String baseUrl;
    private final String serviceKey;
    private final PerformanceRepository performanceRepository;
    private final KopisApiRateLimiter kopisApiRateLimiter;
    private final GenreRepository genreRepository;

    @Override
    public Performance process(Long id) throws Exception {
        Performance performance = performanceRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Performance not found: " + id));

        String url = UriComponentsBuilder.fromUriString(baseUrl + "/pblprfr/" + performance.getKopisId())
                .queryParam("service", serviceKey)
                .toUriString();

        kopisApiRateLimiter.acquire();
        ResponseEntity<byte[]> responseEntity = restTemplate.getForEntity(url, byte[].class);
        String xml = new String(responseEntity.getBody(), StandardCharsets.UTF_8);
        KopisDetailResponse response = xmlMapper.readValue(xml, KopisDetailResponse.class);

        if (response.getItem() == null) {
            log.warn("detail API returned empty for kopisId: {}", performance.getKopisId());
            return performance;
        }

        KopisDetailItem detail = response.getItem();
        List<String> ticketLinks = KopisTicketLinkPolicy.arrange(detail.getRelates());

        performance.fillAreaIfUnknown(detail.getArea());
        boolean free = isFree(detail.getPriceInfo());
        Long minPrice = parseMinPrice(detail.getPriceInfo());
        performance.updateDetail(
                detail.getRunTime(),
                parseAge(detail.getAgeLimit()),
                detail.getSynopsis(),
                ticketLinks,
                free && minPrice == null ? Long.valueOf(0L) : minPrice
        );
        performance.replaceDetailImageUrls(detail.getStyUrls().stream()
                .filter(u -> u != null && !u.isBlank())
                .toList());

        // 메인 장르(shcate/아동/축제)는 목록 수집 Step이 이미 저장했다 — 여기서는 필터가 없어 상세로만
        // 판별되는 보조 장르(무료/대학로)를 최대 장르 수 중 남는 자리에만 채운다.
        List<GenreType> sub = new ArrayList<>();
        if (free) sub.add(GenreType.FREE);
        if (isYes(detail.getDaehakro())) sub.add(GenreType.DAEHAKRO);
        mergeGenres(performance, sub);

        performance.updateCrewInfos(parseCrewInfos(performance, detail.getCastInfo(), detail.getCrewInfo()));

        return performance;
    }

    private static boolean isYes(String flag) {
        return "Y".equalsIgnoreCase(flag == null ? null : flag.trim());
    }

    // KOPIS는 무료 여부 필터가 없어 가격 안내 문구로 판별한다: "전석 무료", "무료" 등이 포함되고
    // 금액("N원")이 하나도 없을 때만 무료로 본다(일부 좌석만 무료인 유료 공연 제외).
    private static boolean isFree(String priceInfo) {
        if (priceInfo == null || priceInfo.isBlank()) return false;
        return priceInfo.contains("무료") && !PRICE_PATTERN.matcher(priceInfo).find();
    }

    private void mergeGenres(Performance performance, List<GenreType> sub) {
        List<GenreEntity> merged = new ArrayList<>(performance.getGenreAssociations().stream()
                .map(ga -> ga.getGenre()).toList());
        for (GenreType type : sub) {
            if (merged.size() >= Performance.MAX_GENRE_COUNT) break;
            addIfAbsent(merged, type);
        }
        performance.replaceGenres(merged);
    }

    private void addIfAbsent(List<GenreEntity> genres, GenreType type) {
        if (genres.stream().anyMatch(g -> g.getGenreType() == type)) return;
        genreRepository.findByGenreType(type).ifPresent(genres::add);
    }

    private Integer parseAge(String ageLimit) {
        if (ageLimit == null || ageLimit.isBlank()) return null;
        Matcher matcher = AGE_PATTERN.matcher(ageLimit);
        return matcher.find() ? Integer.parseInt(matcher.group()) : null;
    }

    private Long parseMinPrice(String priceInfo) {
        if (priceInfo == null || priceInfo.isBlank()) return null;
        Matcher priceMatcher = PRICE_PATTERN.matcher(priceInfo);
        Long minPrice = null;
        while (priceMatcher.find()) {
            StringBuilder sb = new StringBuilder();
            Matcher digitMatcher = DIGIT_PATTERN.matcher(priceMatcher.group(1));
            while (digitMatcher.find()) sb.append(digitMatcher.group());
            if (!sb.isEmpty()) {
                try {
                    long p = Long.parseLong(sb.toString());
                    if (minPrice == null || p < minPrice) minPrice = p;
                } catch (NumberFormatException ignored) {}
            }
        }
        return minPrice;
    }

    // KOPIS는 role에 대응하는 원본 필드가 없어 role은 null로 둔다 — task.md 6번의 orderIndex는
    // 파싱되는 순서(출연 목록 전체 → 스태프 목록 전체) 그대로 채번한다.
    private List<CrewInfo> parseCrewInfos(Performance performance, String castInfo, String crewInfo) {
        List<CrewInfo> result = new ArrayList<>();
        int orderIndex = 0;
        if (castInfo != null && !castInfo.isBlank()) {
            for (String name : castInfo.split(",")) {
                String trimmed = name.trim();
                if (!trimmed.isEmpty()) {
                    result.add(CrewInfo.builder()
                            .performance(performance)
                            .name(trimmed)
                            .castStaff(CastStaff.CAST)
                            .orderIndex(orderIndex++)
                            .build());
                }
            }
        }
        if (crewInfo != null && !crewInfo.isBlank()) {
            for (String name : crewInfo.split(",")) {
                String trimmed = name.trim();
                if (!trimmed.isEmpty()) {
                    result.add(CrewInfo.builder()
                            .performance(performance)
                            .name(trimmed)
                            .castStaff(CastStaff.STAFF)
                            .orderIndex(orderIndex++)
                            .build());
                }
            }
        }
        return result;
    }
}
