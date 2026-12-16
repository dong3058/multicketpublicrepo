package com.yeogong.demo.consent;

// task.md 7-1 — 온보딩 동의 화면에서 받는 약관 항목. SERVICE_TERMS/PRIVACY_POLICY/AGE_OVER_14는
// 회원가입 시 필수(MemberConsentService.saveSignupConsents가 셋 다 agreed=true인지 검증한다).
// MARKETING은 선택이며, 정보통신망법 제50조의 "2년마다 재확인" 의무 대상이라 이력(agreedAt)을
// 근거로 재확인 시점을 계산할 수 있어야 한다.
public enum ConsentType {
    SERVICE_TERMS,
    PRIVACY_POLICY,
    AGE_OVER_14,
    MARKETING
}
