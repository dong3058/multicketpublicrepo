package com.yeogong.demo.util;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("CiHashUtil — HMAC-SHA256 pepper 기반 CI 단방향 해시")
class CiHashUtilTest {

    private static final String PEPPER = "test-pepper-for-unit-test";
    private CiHashUtil ciHashUtil;

    @BeforeEach
    void setUp() {
        ciHashUtil = new CiHashUtil();
        ReflectionTestUtils.setField(ciHashUtil, "pepper", PEPPER);
    }

    // ════════════════════════════════════════════════════════════════════
    //  결정성 — 중복 검출의 전제 조건
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("결정성 — 동일 입력은 항상 동일 결과 (중복 검출 가능)")
    class Determinism {

        @Test
        @DisplayName("같은 CI + 같은 pepper → 호출 횟수에 관계없이 항상 동일한 해시")
        void sameInput_alwaysProducesSameHash() {
            String ci = "ABCDE12345FGHIJ67890";
            String first  = ciHashUtil.hash(ci);
            String second = ciHashUtil.hash(ci);
            assertThat(first).isEqualTo(second);
        }

        @Test
        @DisplayName("서로 다른 CI → 서로 다른 해시 (충돌 없음)")
        void differentCi_producesDifferentHash() {
            assertThat(ciHashUtil.hash("CI_PERSON_A"))
                    .isNotEqualTo(ciHashUtil.hash("CI_PERSON_B"));
        }

        @Test
        @DisplayName("pepper가 다르면 같은 CI라도 다른 해시 — pepper 교체 시 기존 해시 재사용 불가")
        void differentPepper_producesDifferentHashForSameCi() {
            CiHashUtil other = new CiHashUtil();
            ReflectionTestUtils.setField(other, "pepper", "completely-different-pepper");

            String ci = "SAME_CI_VALUE_12345";
            assertThat(ciHashUtil.hash(ci)).isNotEqualTo(other.hash(ci));
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  단방향 — 원문 CI를 역산할 수 없다
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("단방향 암호화 — 해시에서 원문 CI를 추출할 수 없다")
    class OneWay {

        @Test
        @DisplayName("해시 결과가 원문 CI 값과 다르다")
        void result_doesNotEqualRawCi() {
            String ci = "RAW_CI_PLAINTEXT_123";
            assertThat(ciHashUtil.hash(ci)).isNotEqualTo(ci);
        }

        @Test
        @DisplayName("해시 결과에 원문 CI 문자열이 포함되지 않는다")
        void result_doesNotContainRawCi() {
            String ci = "UNIQUE_CI_PLAINTEXT_456";
            assertThat(ciHashUtil.hash(ci)).doesNotContain(ci);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  출력 형식 — HmacSHA256 고정 길이 hex
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("출력 형식 — HmacSHA256 = 32bytes = 64자 소문자 hex")
    class OutputFormat {

        @Test
        @DisplayName("결과는 정확히 64자 소문자 hex 문자열이다")
        void result_is64CharLowercaseHex() {
            String hash = ciHashUtil.hash("ANY_CI_VALUE");
            assertThat(hash)
                    .hasSize(64)
                    .matches("[0-9a-f]{64}");
        }

        @Test
        @DisplayName("CI 길이가 달라도 출력 해시 길이는 항상 64자로 고정된다")
        void outputLength_isAlways64_regardlessOfInputLength() {
            assertThat(ciHashUtil.hash("A")).hasSize(64);
            assertThat(ciHashUtil.hash("A".repeat(100))).hasSize(64);
        }
    }
}
