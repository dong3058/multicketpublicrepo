package com.yeogong.demo.member;

import com.querydsl.jpa.impl.JPAQueryFactory;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.member.domain.entity.BusinessAuth;
import com.yeogong.demo.member.domain.entity.QBusinessAuth;
import com.yeogong.demo.payment.BankCode;
import com.yeogong.demo.util.crypto.AccountNumberEncryptor;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * BusinessAuth.accountNumber(정산 계좌번호) AES-256-GCM 암복호화 검증 — Member.phoneNumber와 동일한
 * 방식(랜덤 IV, 매 저장마다 다른 암호문)이다. {@code PhoneNumberEncryptionTest}와 같은 패턴을 따른다.
 *
 * <ul>
 *   <li>실 PostgreSQL 사용 (Replace.NONE) — application-test.yaml 기반</li>
 *   <li>각 테스트는 @Transactional 롤백으로 격리</li>
 *   <li>JdbcTemplate으로 DB 원본 값을 직접 확인해 암호화 여부를 검증한다</li>
 * </ul>
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, AccountNumberEncryptor.class})
@DisplayName("BusinessAuth.accountNumber 암복호화 통합 테스트")
class BusinessAuthAccountNumberEncryptionTest {

    @Autowired TestEntityManager em;
    @Autowired JPAQueryFactory   queryFactory;
    @Autowired JdbcTemplate      jdbcTemplate;

    private static final String PLAIN_ACCOUNT_NUMBER = "110123456789";

    @Nested
    @DisplayName("JPA save · find")
    class JpaSaveAndFind {

        @Test
        @DisplayName("저장 시 DB 컬럼에는 평문이 아닌 Base64 암호문이 들어간다")
        void save_stores_ciphertext_not_plaintext() {
            BusinessAuth saved = persistBusinessAuth(1L, PLAIN_ACCOUNT_NUMBER);
            em.flush();

            String raw = jdbcTemplate.queryForObject(
                    "SELECT account_number FROM business_auth WHERE id = ?",
                    String.class, saved.getId());

            assertThat(raw).isNotNull().isNotEqualTo(PLAIN_ACCOUNT_NUMBER);
            assertThatCode(() -> Base64.getDecoder().decode(raw)).doesNotThrowAnyException();
            // IV(12) + GCM 태그(16) = 최소 28바이트
            assertThat(Base64.getDecoder().decode(raw).length).isGreaterThanOrEqualTo(28);
        }

        @Test
        @DisplayName("em.find() 로 조회 시 accountNumber가 평문으로 복호화된다")
        void find_returns_decrypted_plaintext() {
            BusinessAuth saved = persistBusinessAuth(2L, PLAIN_ACCOUNT_NUMBER);
            Long id = saved.getId();
            em.flush();
            em.clear();

            BusinessAuth found = em.find(BusinessAuth.class, id);

            assertThat(found.getAccountNumber()).isEqualTo(PLAIN_ACCOUNT_NUMBER);
        }

        @Test
        @DisplayName("동일 평문을 두 번 저장하면 DB 값이 서로 다르다 (랜덤 IV 보장)")
        void same_plaintext_produces_different_ciphertext_each_time() {
            BusinessAuth saved1 = persistBusinessAuth(3L, PLAIN_ACCOUNT_NUMBER);
            BusinessAuth saved2 = persistBusinessAuth(4L, PLAIN_ACCOUNT_NUMBER);
            em.flush();

            String raw1 = jdbcTemplate.queryForObject(
                    "SELECT account_number FROM business_auth WHERE id = ?", String.class, saved1.getId());
            String raw2 = jdbcTemplate.queryForObject(
                    "SELECT account_number FROM business_auth WHERE id = ?", String.class, saved2.getId());

            assertThat(raw1).isNotEqualTo(raw2);
        }

        @Test
        @DisplayName("accountNumber 수정(update) 시에도 새 값이 암호화되어 저장된다")
        void update_also_encrypts_new_value() {
            String newAccountNumber = "999888777666";
            BusinessAuth saved = persistBusinessAuth(5L, PLAIN_ACCOUNT_NUMBER);
            em.flush();
            em.clear();

            BusinessAuth managed = em.find(BusinessAuth.class, saved.getId());
            managed.update(newAccountNumber, managed.getBankCode());
            em.flush();
            em.clear();

            String raw = jdbcTemplate.queryForObject(
                    "SELECT account_number FROM business_auth WHERE id = ?", String.class, saved.getId());
            BusinessAuth reloaded = em.find(BusinessAuth.class, saved.getId());

            assertThat(raw).isNotEqualTo(newAccountNumber);
            assertThat(reloaded.getAccountNumber()).isEqualTo(newAccountNumber);
        }
    }

    @Nested
    @DisplayName("QueryDSL — Projection · entity fetch")
    class QueryDslFetch {

        @Test
        @DisplayName("단일 컬럼 Projection — accountNumber select → 복호화된 평문 반환")
        void single_column_projection_returns_decrypted_value() {
            BusinessAuth saved = persistBusinessAuth(6L, PLAIN_ACCOUNT_NUMBER);
            em.flush();
            em.clear();

            QBusinessAuth ba = QBusinessAuth.businessAuth;
            String result = queryFactory
                    .select(ba.accountNumber)
                    .from(ba)
                    .where(ba.id.eq(saved.getId()))
                    .fetchOne();

            assertThat(result).isEqualTo(PLAIN_ACCOUNT_NUMBER);
        }

        @Test
        @DisplayName("selectFrom(businessAuth) 전체 엔티티 fetch → accountNumber가 복호화된 평문이다")
        void full_entity_select_returns_decrypted_account_number() {
            BusinessAuth saved = persistBusinessAuth(7L, PLAIN_ACCOUNT_NUMBER);
            em.flush();
            em.clear();

            QBusinessAuth ba = QBusinessAuth.businessAuth;
            BusinessAuth found = queryFactory
                    .selectFrom(ba)
                    .where(ba.id.eq(saved.getId()))
                    .fetchOne();

            assertThat(found).isNotNull();
            assertThat(found.getAccountNumber()).isEqualTo(PLAIN_ACCOUNT_NUMBER);
        }
    }

    @Nested
    @DisplayName("암호화 값 구조 검증")
    class CiphertextStructure {

        @Test
        @DisplayName("DB 암호문을 Base64 디코딩하면 IV(12바이트) + 암호화 데이터 구조다")
        void ciphertext_starts_with_12_byte_iv() {
            BusinessAuth saved = persistBusinessAuth(8L, PLAIN_ACCOUNT_NUMBER);
            em.flush();

            String raw = jdbcTemplate.queryForObject(
                    "SELECT account_number FROM business_auth WHERE id = ?", String.class, saved.getId());

            byte[] decoded = Base64.getDecoder().decode(raw);
            int expectedLength = 12 + PLAIN_ACCOUNT_NUMBER.getBytes().length + 16;
            assertThat(decoded.length).isEqualTo(expectedLength);
        }

        @Test
        @DisplayName("DB에 저장된 암호문은 표준 Base64 문자셋만 포함한다")
        void ciphertext_is_valid_base64() {
            BusinessAuth saved = persistBusinessAuth(9L, PLAIN_ACCOUNT_NUMBER);
            em.flush();

            String raw = jdbcTemplate.queryForObject(
                    "SELECT account_number FROM business_auth WHERE id = ?", String.class, saved.getId());

            assertThat(raw).matches("[A-Za-z0-9+/]+=*");
        }
    }

    private BusinessAuth persistBusinessAuth(Long memberId, String accountNumber) {
        BusinessAuth businessAuth = BusinessAuth.builder()
                .memberId(memberId)
                .accountNumber(accountNumber)
                .bankCode(BankCode.KOOKMIN)
                .build();
        em.persist(businessAuth);
        return businessAuth;
    }
}
