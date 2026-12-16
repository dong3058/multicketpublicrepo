package com.yeogong.demo.member.business;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("PartnerFieldRules — KG이니시스 정보등록 필드 규칙(Base64 인코딩 후 길이 기준)")
class PartnerFieldRulesTest {

    private static final String NAME = "홍길동";
    private static final String ACCOUNT = "110123456789";
    private static final String PHONE = "01012345678";
    private static final String EMAIL = "creator@test.com";
    private static final String BIRTH = "19900101";

    @Test
    @DisplayName("정상 값은 통과한다")
    void valid() {
        assertThatCode(() -> PartnerFieldRules.validate(NAME, ACCOUNT, PHONE, EMAIL, BIRTH)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("휴대전화번호는 숫자만 남긴다 — 하이픈 포함 13자도 숫자 11자리(인코딩 후 16byte)로 보낸다")
    void normalizePhone() {
        assertThat(PartnerFieldRules.normalizePhoneNumber("010-1234-5678")).isEqualTo(PHONE);
        assertThat(PartnerFieldRules.encodedLength(PHONE)).isEqualTo(16);
        assertThat(PartnerFieldRules.normalizePhoneNumber(null)).isNull();
    }

    @Nested
    @DisplayName("Base64 인코딩 후 길이")
    class EncodedLength {

        @Test
        @DisplayName("대표자명 30byte — 한글 7자(평문 21byte → 28자)는 통과, 8자(24byte → 32자)는 거절")
        void representativeName() {
            assertThatCode(() -> PartnerFieldRules.validate("가나다라마바사", ACCOUNT, PHONE, EMAIL, BIRTH))
                    .doesNotThrowAnyException();
            assertThatThrownBy(() -> PartnerFieldRules.validate("가나다라마바사아", ACCOUNT, PHONE, EMAIL, BIRTH))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("대표자명");
        }

        @Test
        @DisplayName("계좌번호 20byte — 15자리(→ 20자)는 통과, 16자리(→ 24자)는 거절")
        void accountNumber() {
            assertThatCode(() -> PartnerFieldRules.validate(NAME, "1".repeat(15), PHONE, EMAIL, BIRTH))
                    .doesNotThrowAnyException();
            assertThatThrownBy(() -> PartnerFieldRules.validate(NAME, "1".repeat(16), PHONE, EMAIL, BIRTH))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("계좌번호");
        }

        @Test
        @DisplayName("이메일 60byte — 45자(→ 60자)는 통과, 46자는 거절")
        void email() {
            String email45 = "a".repeat(36) + "@test.com"; // 45자
            assertThatCode(() -> PartnerFieldRules.validate(NAME, ACCOUNT, PHONE, email45, BIRTH))
                    .doesNotThrowAnyException();
            assertThatThrownBy(() -> PartnerFieldRules.validate(NAME, ACCOUNT, PHONE, "b" + email45, BIRTH))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("이메일");
        }

        @Test
        @DisplayName("휴대전화번호 20byte — 하이픈을 빼지 않은 값(13자 → 20자)도 길이는 맞지만 숫자만 허용한다")
        void phoneMustBeDigits() {
            assertThatThrownBy(() -> PartnerFieldRules.validate(NAME, ACCOUNT, "010-1234-5678", EMAIL, BIRTH))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("숫자만");
        }
    }

    @Nested
    @DisplayName("허용 문자·형식")
    class Format {

        @ParameterizedTest
        @ValueSource(strings = {"홍길동", "Hong Gil-dong", "김(주)", "O'Neil", "A&B/C", "이·김", "J.R. Kim, Jr"})
        @DisplayName("예금주명 허용 문자 — 한글, 영문, 숫자, 공백, ( ) & / - ' , . ·")
        void allowedNames(String name) {
            assertThatCode(() -> PartnerFieldRules.validate(name, ACCOUNT, PHONE, EMAIL, BIRTH)).doesNotThrowAnyException();
        }

        @ParameterizedTest
        @ValueSource(strings = {"홍길동!", "김_철수", "李明", "이름#1"})
        @DisplayName("그 외 문자가 섞인 예금주명은 거절")
        void disallowedNames(String name) {
            assertThatThrownBy(() -> PartnerFieldRules.validate(name, ACCOUNT, PHONE, EMAIL, BIRTH))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("예금주명");
        }

        @Test
        @DisplayName("계좌번호에 숫자가 아닌 문자가 있으면 거절")
        void accountDigitsOnly() {
            assertThatThrownBy(() -> PartnerFieldRules.validate(NAME, "110-123-456789", PHONE, EMAIL, BIRTH))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("숫자만");
        }

        @Test
        @DisplayName("생년월일은 평문 yyyyMMdd 8자리 — Base64(12자)로는 8byte를 맞출 수 없어 평문으로 검사")
        void birthDate() {
            assertThatThrownBy(() -> PartnerFieldRules.validate(NAME, ACCOUNT, PHONE, EMAIL, "1990011"))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> PartnerFieldRules.validate(NAME, ACCOUNT, PHONE, EMAIL, null))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        @DisplayName("필수 값(휴대전화번호 등)이 없으면 거절")
        void required() {
            assertThatThrownBy(() -> PartnerFieldRules.validate(NAME, ACCOUNT, null, EMAIL, BIRTH))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("휴대전화번호");
        }
    }
}
