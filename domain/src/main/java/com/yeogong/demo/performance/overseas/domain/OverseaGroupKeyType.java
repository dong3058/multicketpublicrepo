package com.yeogong.demo.performance.overseas.domain;

/**
 * 공연 묶음 키({@link OverseaGroupKey})가 어떤 기준으로 만들어졌는지. 키 접두어와 1:1이며, 묶음이 생길 때
 * 키 접두어로 정해진다. 100 changelog는 기존 회차를 옮기며 EVENT를 직접 넣는다.
 */
public enum OverseaGroupKeyType {
    /** attraction id + venue id */
    ATTRACTION_VENUE("A:"),
    /** attraction이 없어 공연명 + venue id */
    NAME_VENUE("N:"),
    /** venue를 몰라 회차 단독(기존 수집분 이관 포함) */
    EVENT("E:");

    private final String prefix;

    OverseaGroupKeyType(String prefix) {
        this.prefix = prefix;
    }

    public String prefix() {
        return prefix;
    }

    public static OverseaGroupKeyType of(String groupKey) {
        for (OverseaGroupKeyType type : values()) {
            if (groupKey != null && groupKey.startsWith(type.prefix)) return type;
        }
        throw new IllegalArgumentException("알 수 없는 공연 묶음 키: " + groupKey);
    }
}
