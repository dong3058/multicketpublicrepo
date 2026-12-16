package com.yeogong.demo.s3file.domain;

public enum S3RefType {

    PERFORMANCE_POSTER("s3.performance.poster"),
    PERFORMANCE_DETAIL_IMAGE("s3.performance.detail"),
    CREW_PROFILE("s3.crew.profile"),
    MEMBER_PROFILE("s3.member.profile"),
    // task.md 추가 지시 1번 — 홈 프로모 배너 이미지. 다른 refType과 동일하게 /s3/presignurl로
    // presign을 발급받아 그 결과 CDN URL을 Banner.imageUrl에 그대로 저장한다.
    BANNER_IMAGE("s3.banner.image");

    private final String routingKey;

    S3RefType(String routingKey) {
        this.routingKey = routingKey;
    }

    public String getRoutingKey() {
        return routingKey;
    }
}
