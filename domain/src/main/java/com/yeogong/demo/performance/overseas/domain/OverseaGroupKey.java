package com.yeogong.demo.performance.overseas.domain;

import java.util.Locale;

/**
 * 회차를 카드 하나로 묶는 키. Ticketmaster에는 시리즈·상위 공연 식별자가 없어 목록 응답의 attraction/venue id로
 * 직접 묶는다 — 같은 공연이라도 공연장이 다르면 다른 카드다. 접두어가 {@link OverseaGroupKeyType}이다.
 *
 * <ul>
 *   <li>attraction과 venue가 다 있으면 {@code A:<attractionId>|V:<venueId>}</li>
 *   <li>attraction이 없으면 공연명으로 대신한다: {@code N:<소문자 공연명>|V:<venueId>}</li>
 *   <li>venue가 없으면 공연장이 같은지 알 수 없어 묶지 않는다: {@code E:<ticketmasterId>}</li>
 * </ul>
 *
 * <p>{@code E:} 키는 100 changelog가 attraction/venue id를 모르는 기존 회차에 붙인 키와 같다.</p>
 */
public final class OverseaGroupKey {

    private OverseaGroupKey() {
    }

    public static String of(String attractionId, String venueId, String name, String ticketmasterId) {
        if (isBlank(venueId)) return OverseaGroupKeyType.EVENT.prefix() + ticketmasterId;
        if (!isBlank(attractionId)) return OverseaGroupKeyType.ATTRACTION_VENUE.prefix() + attractionId + "|V:" + venueId;
        if (!isBlank(name)) return OverseaGroupKeyType.NAME_VENUE.prefix() + name.trim().toLowerCase(Locale.ROOT) + "|V:" + venueId;
        return OverseaGroupKeyType.EVENT.prefix() + ticketmasterId;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
