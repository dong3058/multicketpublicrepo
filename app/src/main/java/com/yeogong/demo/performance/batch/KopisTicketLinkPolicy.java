package com.yeogong.demo.performance.batch;

import com.yeogong.demo.performance.dto.KopisRelateItem;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * KOPIS 상세(/pblprfr)의 예매처 목록(relates)을 화면에 노출할 링크 목록으로 정리한다.
 *
 * <ul>
 *   <li>제외: 불안정하거나 예매 시 별도 권한이 필요한 사이트는 노출하지 않는다.</li>
 *   <li>우선: 공공 도메인(.go.kr / .or.kr) 다음 무료 플랫폼 순으로 맨 앞에 둔다.</li>
 *   <li>나머지: KOPIS가 내려준 순서 그대로 둔다. 같은 그룹 안에서도 KOPIS 순서를 유지한다.</li>
 * </ul>
 *
 * <p>도메인은 호스트가 그 도메인과 같거나 그 하위 도메인일 때 일치로 본다(www.tmon.co.kr도 제외).
 * 제외 판정이 공공 패턴보다 먼저라 nanumticket.or.kr은 .or.kr이어도 빠진다.</p>
 *
 * <p>{@link #removeExcluded(List)}는 이미 저장된 ticket_links에서 제외 목록에 새로 걸린 링크(예:
 * gongki.com, clipservice.co.kr 추가분)만 걷어내는 용도로, KOPIS를 다시 조회하지 않는다.</p>
 */
public final class KopisTicketLinkPolicy {

    private static final List<String> EXCLUDED_DOMAINS = List.of(
            "wemakeprice.com", "tmon.co.kr", "nanumticket.or.kr", "ticket.co-star.kr",
            "gongki.com", "clipservice.co.kr");
    private static final List<String> PUBLIC_SUFFIXES = List.of(".go.kr", ".or.kr");
    private static final List<String> FREE_PLATFORM_DOMAINS = List.of(
            "timeticket.co.kr", "playticket.co.kr", "maketicket.co.kr",
            "booking.kakao.com", "tinyticket.net", "lgart.com");

    private static final int PUBLIC_RANK = 0;
    private static final int FREE_PLATFORM_RANK = 1;
    private static final int REST_RANK = 2;

    private KopisTicketLinkPolicy() {
    }

    public static List<String> arrange(List<KopisRelateItem> relates) {
        if (relates == null) return List.of();
        Set<String> urls = new LinkedHashSet<>();
        for (KopisRelateItem relate : relates) {
            String url = relate == null || relate.getUrl() == null ? null : relate.getUrl().trim();
            if (url == null || url.isEmpty()) continue;
            if (matchesAny(host(url), EXCLUDED_DOMAINS)) continue;
            urls.add(url);
        }
        // List.sort는 안정 정렬이라 같은 순위끼리는 KOPIS 순서가 유지된다.
        List<String> arranged = new ArrayList<>(urls);
        arranged.sort(Comparator.comparingInt(KopisTicketLinkPolicy::rank));
        return arranged;
    }

    /**
     * 이미 저장된(과거 정책으로 정리된) ticket_links에서 현재 제외 목록에 걸리는 링크만 걷어낸다.
     * KOPIS를 다시 조회하지 않고 로컬에서 거르는 용도라 재정렬은 하지 않는다 — 제외 목록 추가는
     * 순위(공공/무료 플랫폼) 판정에 영향을 주지 않으므로 나머지 순서는 그대로 유지돼도 된다.
     */
    public static List<String> removeExcluded(List<String> urls) {
        if (urls == null) return List.of();
        List<String> result = new ArrayList<>();
        for (String url : urls) {
            if (url == null || url.isBlank()) continue;
            if (matchesAny(host(url), EXCLUDED_DOMAINS)) continue;
            result.add(url);
        }
        return result;
    }

    private static int rank(String url) {
        String host = host(url);
        if (PUBLIC_SUFFIXES.stream().anyMatch(host::endsWith)) return PUBLIC_RANK;
        if (matchesAny(host, FREE_PLATFORM_DOMAINS)) return FREE_PLATFORM_RANK;
        return REST_RANK;
    }

    private static boolean matchesAny(String host, List<String> domains) {
        return domains.stream().anyMatch(d -> host.equals(d) || host.endsWith("." + d));
    }

    // KOPIS는 스킴 없이 "www.example.com/..."처럼 주기도 해 URI 파싱 대신 직접 잘라낸다.
    // ShareVendorNames(공유 카드 예매처 표시명 추정)도 이 파싱을 그대로 재사용한다.
    public static String host(String url) {
        String s = url.toLowerCase(Locale.ROOT);
        int scheme = s.indexOf("://");
        if (scheme >= 0) s = s.substring(scheme + 3);
        int userInfo = s.indexOf('@');
        int pathStart = indexOfFirst(s, "/?#");
        if (userInfo >= 0 && userInfo < pathStart) s = s.substring(userInfo + 1);
        int end = indexOfFirst(s, "/?#:");
        return s.substring(0, end);
    }

    private static int indexOfFirst(String s, String chars) {
        for (int i = 0; i < s.length(); i++) {
            if (chars.indexOf(s.charAt(i)) >= 0) return i;
        }
        return s.length();
    }
}
