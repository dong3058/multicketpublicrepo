package com.yeogong.demo.payment.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** {@link RefundPeriodGuideResolver} — 순수 매핑 함수라 목 없이 값만 검증한다. */
class RefundPeriodGuideResolverTest {

    @Test
    @DisplayName("null(무료 주문 등 결제수단 없음) → null")
    void nullPaymentMethod_returnsNull() {
        assertThat(RefundPeriodGuideResolver.describe(null)).isNull();
    }

    @Test
    @DisplayName("카드 → 안내 문구 반환")
    void card_returnsGuide() {
        assertThat(RefundPeriodGuideResolver.describe("카드")).isNotBlank();
    }

    @Test
    @DisplayName("간편결제(kakaopay)처럼 provider가 붙어도 접두사로 매칭한다")
    void easyPayWithProvider_matchesByPrefix() {
        assertThat(RefundPeriodGuideResolver.describe("간편결제(kakaopay)")).isNotBlank();
        assertThat(RefundPeriodGuideResolver.describe("간편결제")).isNotBlank();
    }

    @Test
    @DisplayName("계좌이체/가상계좌/휴대폰 소액결제도 안내 문구를 반환한다")
    void otherKnownMethods_returnGuide() {
        assertThat(RefundPeriodGuideResolver.describe("계좌이체")).isNotBlank();
        assertThat(RefundPeriodGuideResolver.describe("가상계좌")).isNotBlank();
        assertThat(RefundPeriodGuideResolver.describe("휴대폰 소액결제")).isNotBlank();
    }

    @Test
    @DisplayName("안내 기준이 없는 결제수단(편의점 결제/상품권/암호화폐/기타) → null(생략)")
    void unmappedMethods_returnNull() {
        assertThat(RefundPeriodGuideResolver.describe("편의점 결제")).isNull();
        assertThat(RefundPeriodGuideResolver.describe("상품권")).isNull();
        assertThat(RefundPeriodGuideResolver.describe("암호화폐")).isNull();
        assertThat(RefundPeriodGuideResolver.describe("기타")).isNull();
    }
}
