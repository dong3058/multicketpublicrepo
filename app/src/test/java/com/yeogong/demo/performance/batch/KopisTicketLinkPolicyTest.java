package com.yeogong.demo.performance.batch;

import com.yeogong.demo.performance.dto.KopisRelateItem;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class KopisTicketLinkPolicyTest {

    private static List<KopisRelateItem> relates(String... urls) {
        return Arrays.stream(urls).map(url -> {
            KopisRelateItem item = new KopisRelateItem();
            ReflectionTestUtils.setField(item, "url", url);
            return item;
        }).toList();
    }

    @Test
    @DisplayName("제외 도메인은 하위 도메인까지 노출하지 않는다")
    void excludedDomains_removed() {
        List<String> result = KopisTicketLinkPolicy.arrange(relates(
                "https://www.wemakeprice.com/deal/1",
                "http://tmon.co.kr/x",
                "https://nanumticket.or.kr/a",
                "https://ticket.co-star.kr/b",
                "https://www.gongki.com/c",
                "https://clipservice.co.kr/d",
                "https://tickets.interpark.com/goods/1"));

        assertThat(result).containsExactly("https://tickets.interpark.com/goods/1");
    }

    @Test
    @DisplayName("removeExcluded는 재조회 없이 이미 저장된 목록에서 제외 도메인만 걷어낸다")
    void removeExcluded_filtersWithoutReranking() {
        List<String> result = KopisTicketLinkPolicy.removeExcluded(List.of(
                "https://www.gongki.com/1",
                "https://ticket.yes24.com/2",
                "https://clipservice.co.kr/3",
                "https://tickets.interpark.com/4"));

        assertThat(result).containsExactly(
                "https://ticket.yes24.com/2",
                "https://tickets.interpark.com/4");
        assertThat(KopisTicketLinkPolicy.removeExcluded(null)).isEmpty();
    }

    @Test
    @DisplayName("공공 도메인 다음 무료 플랫폼을 맨 앞에 두고, 나머지는 KOPIS 순서를 유지한다")
    void prioritizesPublicThenFreePlatforms() {
        List<String> result = KopisTicketLinkPolicy.arrange(relates(
                "https://tickets.interpark.com/goods/1",
                "https://www.timeticket.co.kr/1",
                "https://ticket.yes24.com/2",
                "https://www.sejongpac.or.kr/3",
                "https://booking.kakao.com/4",
                "https://www.culture.go.kr/5",
                "https://ticket.melon.com/6"));

        assertThat(result).containsExactly(
                "https://www.sejongpac.or.kr/3",
                "https://www.culture.go.kr/5",
                "https://www.timeticket.co.kr/1",
                "https://booking.kakao.com/4",
                "https://tickets.interpark.com/goods/1",
                "https://ticket.yes24.com/2",
                "https://ticket.melon.com/6");
    }

    @Test
    @DisplayName("스킴 없는 링크와 포트가 붙은 링크도 도메인으로 판별한다")
    void parsesHostWithoutSchemeOrWithPort() {
        List<String> result = KopisTicketLinkPolicy.arrange(relates(
                "ticket.yes24.com/1",
                "www.lgart.com:8080/2",
                "tmon.co.kr/3"));

        assertThat(result).containsExactly("www.lgart.com:8080/2", "ticket.yes24.com/1");
    }

    @Test
    @DisplayName("빈 링크와 중복 링크는 건너뛰고, 목록이 없으면 빈 목록을 돌려준다")
    void skipsBlankAndDuplicates() {
        assertThat(KopisTicketLinkPolicy.arrange(relates(" ", "https://a.com", " https://a.com ")))
                .containsExactly("https://a.com");
        assertThat(KopisTicketLinkPolicy.arrange(null)).isEmpty();
    }

    @Test
    @DisplayName("도메인 이름이 비슷하기만 한 호스트는 일치로 보지 않는다")
    void doesNotMatchLookalikeHosts() {
        List<String> result = KopisTicketLinkPolicy.arrange(relates(
                "https://nottmon.co.kr/1",
                "https://faketimeticket.co.kr/2"));

        assertThat(result).containsExactly("https://nottmon.co.kr/1", "https://faketimeticket.co.kr/2");
    }
}
