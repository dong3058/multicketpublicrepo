package com.yeogong.demo.exception;

/**
 * KG이니시스 API(계좌인증 acctchk/AML 정보등록·지급요청)를 직접 호출하는 엔드포인트가 컨트롤러
 * 단에서 의도적으로 막혀 있을 때 던져진다(task.md, "KG이니시스 API 임시 비활성화" 항목).
 * {@code IniServiceAvailabilityGuard} 참고 — 실제 HTTP 호출까지 가지 않고 컨트롤러 진입 시점에
 * 바로 막는다.
 */
public class IniServiceTemporarilyDisabledException extends RuntimeException {

    public IniServiceTemporarilyDisabledException(String message) {
        super(message);
    }
}
