package com.yeogong.demo.payment;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

/**
 * KG이니시스 AML API(정보등록·지급요청)의 X-Request-ID 생성기.
 *
 * <p>매뉴얼(https://manual.inicis.com/iniweb/opmall_aml.html, X-Request-ID 참고사항)의 생성 규칙을 그대로 따른다:
 * {@code UUID.randomUUID() + "-" + KST yyyyMMddHHmmssS}, 결과 54byte
 * (예: {@code 571c0616-e92d-48ec-886d-beaa5d4661f1-20250605190351233}). UUID만 보내면 이니시스가
 * EH03("X-Request-ID 정상적인 값이 아닙니다")으로 거절한다. 매뉴얼 샘플의 {@code S}는 밀리초를 자리 채움 없이
 * 찍어 길이가 흔들릴 수 있어, 샘플 결과(17자리)와 같은 길이가 항상 나오도록 {@code SSS}로 쓴다.</p>
 *
 * <p>매 호출마다 새 값이다 — 같은 요청을 재시도할 때 같은 값을 써야 하는 지급요청은 생성한 값을 정산
 * ({@code Settlement.transferId})에 저장해 재사용한다.</p>
 */
public final class IniRequestId {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    private IniRequestId() {
    }

    public static String generate() {
        return generate(Clock.system(KST));
    }

    static String generate(Clock clock) {
        return UUID.randomUUID() + "-" + LocalDateTime.now(clock.withZone(KST)).format(TIMESTAMP);
    }
}
