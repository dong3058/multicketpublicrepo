package com.yeogong.demo.share;

import com.yeogong.demo.performance.batch.KopisTicketLinkPolicy;

import java.util.Map;

/**
 * 공유 카드(GET /p/{id})에 "{예매처}에서 예매" 버튼을 보여주기 위한 표시명 추정.
 * {@link com.yeogong.demo.performance.Performance#getTicketLinks()}는 URL만 저장하고 예매처
 * 이름은 따로 저장하지 않아서(별도 vendor 테이블 없음), 알려진 도메인은 한글 이름으로 매핑하고
 * 모르는 도메인은 호스트명을 그대로 보여준다.
 */
public final class ShareVendorNames {

    private static final Map<String, String> KNOWN_VENDORS = Map.ofEntries(
            Map.entry("ticket.interpark.com", "인터파크"),
            Map.entry("tickets.interpark.com", "인터파크"),
            Map.entry("ticketlink.co.kr", "티켓링크"),
            Map.entry("ticket.yes24.com", "YES24"),
            Map.entry("booking.kakao.com", "카카오 예매"),
            Map.entry("ticket.melon.com", "멜론티켓"),
            Map.entry("timeticket.co.kr", "타임티켓"),
            Map.entry("playticket.co.kr", "플레이티켓"),
            Map.entry("maketicket.co.kr", "메이크티켓"),
            Map.entry("tinyticket.net", "타이니티켓"),
            Map.entry("lgart.com", "LG아트센터")
    );

    private ShareVendorNames() {
    }

    public static String resolve(String url) {
        String host = KopisTicketLinkPolicy.host(url);
        String known = KNOWN_VENDORS.get(host);
        if (known != null) return known;
        return host.startsWith("www.") ? host.substring(4) : host;
    }
}
