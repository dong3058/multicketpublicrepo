package com.yeogong.demo.inquiry;

/**
 * 문의 처리 상태. 전이 규칙은 {@code InquiryStateMachineConfig} 참고.
 *
 * <p>과거엔 {@code IN_PROGRESS}도 있었지만 실제로 설정되는 곳이 코드 전체에 한 곳도 없어(enum 정의와
 * Swagger 문서 문자열에만 존재) 제거했다. 그 대신 "반려" 개념인 {@code REJECTED}를 새로 추가했다.</p>
 */
public enum InquiryStatus {
    PENDING, COMPLETED, REJECTED
}
