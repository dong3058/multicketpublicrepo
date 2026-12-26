package com.yeogong.demo.member;

import com.querydsl.jpa.impl.JPAQueryFactory;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.domain.entity.QMember;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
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
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 휴대폰 번호 AES-256-GCM 암복호화 검증.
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
@Import({JpaConfig.class, PhoneEncryptor.class})
@DisplayName("PhoneNumber 암복호화 통합 테스트")
class PhoneNumberEncryptionTest {

    @Autowired TestEntityManager em;
    @Autowired JPAQueryFactory   queryFactory;
    @Autowired JdbcTemplate      jdbcTemplate;

    private static final String PLAIN_PHONE = "01012345678";

    // ════════════════════════════════════════════════════════════════════
    //  JPA save / find
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("JPA save · find")
    class JpaSaveAndFind {

        @Test
        @DisplayName("저장 시 DB 컬럼에는 평문이 아닌 Base64 암호문이 들어간다")
        void save_stores_ciphertext_not_plaintext() {
            persistMember("save-enc@test.com", PLAIN_PHONE);
            em.flush();

            String raw = jdbcTemplate.queryForObject(
                    "SELECT phone_number FROM member WHERE email = ?",
                    String.class, "save-enc@test.com");

            assertThat(raw).isNotNull().isNotEqualTo(PLAIN_PHONE);
            // AES-GCM 출력은 Base64로 인코딩됨 — 디코딩 시 예외 없어야 함
            assertThatCode(() -> Base64.getDecoder().decode(raw)).doesNotThrowAnyException();
            // 최소 크기: GCM IV(12) + GCM 태그(16) = 28 bytes → Base64 40자 이상
            assertThat(Base64.getDecoder().decode(raw).length).isGreaterThanOrEqualTo(28);
        }

        @Test
        @DisplayName("em.find() 로 조회 시 phoneNumber가 평문으로 복호화된다")
        void find_returns_decrypted_plaintext() {
            Member saved = persistMember("find-dec@test.com", PLAIN_PHONE);
            Long id = saved.getId();
            em.flush();
            em.clear();

            Member found = em.find(Member.class, id);

            assertThat(found.getPhoneNumber()).isEqualTo(PLAIN_PHONE);
        }

        @Test
        @DisplayName("동일 평문을 두 번 저장하면 DB 값이 서로 다르다 (랜덤 IV 보장)")
        void same_plaintext_produces_different_ciphertext_each_time() {
            persistMember("iv-a@test.com", PLAIN_PHONE);
            persistMember("iv-b@test.com", PLAIN_PHONE);
            em.flush();

            String raw1 = jdbcTemplate.queryForObject(
                    "SELECT phone_number FROM member WHERE email = ?", String.class, "iv-a@test.com");
            String raw2 = jdbcTemplate.queryForObject(
                    "SELECT phone_number FROM member WHERE email = ?", String.class, "iv-b@test.com");

            assertThat(raw1).isNotEqualTo(raw2);
        }

        @Test
        @DisplayName("phoneNumber null 저장 → DB null, 조회 시도 null")
        void null_phone_is_stored_and_returned_as_null() {
            Member saved = buildMemberWithoutPhone("null-phone@test.com");
            em.persist(saved);
            Long id = saved.getId();
            em.flush();
            em.clear();

            String raw   = jdbcTemplate.queryForObject(
                    "SELECT phone_number FROM member WHERE email = ?",
                    String.class, "null-phone@test.com");
            Member found = em.find(Member.class, id);

            assertThat(raw).isNull();
            assertThat(found.getPhoneNumber()).isNull();
        }

        @Test
        @DisplayName("phoneNumber 업데이트 시에도 새 값이 암호화되어 저장된다")
        void update_also_encrypts_new_value() {
            String newPhone = "010-9999-0000";
            Member saved = persistMember("update-enc@test.com", PLAIN_PHONE);
            em.flush();
            em.clear();

            Member managed = em.find(Member.class, saved.getId());
            managed.updateVerificationInfo(newPhone, null, 1995, 6, 10, Gender.MALE, null);
            em.flush();
            em.clear();

            String raw   = jdbcTemplate.queryForObject(
                    "SELECT phone_number FROM member WHERE email = ?",
                    String.class, "update-enc@test.com");
            Member reloaded = em.find(Member.class, saved.getId());

            assertThat(raw).isNotEqualTo(newPhone);
            assertThat(reloaded.getPhoneNumber()).isEqualTo(newPhone);
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  QueryDSL — Projections & entity fetch
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("QueryDSL — Projection · entity fetch")
    class QueryDslFetch {

        @Test
        @DisplayName("단일 컬럼 Projection — member.phoneNumber select → 복호화된 평문 반환")
        void single_column_projection_returns_decrypted_value() {
            persistMember("qdsl-col@test.com", PLAIN_PHONE);
            em.flush();
            em.clear();

            QMember m = QMember.member;
            String result = queryFactory
                    .select(m.phoneNumber)
                    .from(m)
                    .where(m.email.eq("qdsl-col@test.com"))
                    .fetchOne();

            assertThat(result).isEqualTo(PLAIN_PHONE);
        }

        @Test
        @DisplayName("selectFrom(member) 전체 엔티티 fetch → phoneNumber가 복호화된 평문이다")
        void full_entity_select_returns_decrypted_phone() {
            persistMember("qdsl-entity@test.com", PLAIN_PHONE);
            em.flush();
            em.clear();

            QMember m = QMember.member;
            Member found = queryFactory
                    .selectFrom(m)
                    .where(m.email.eq("qdsl-entity@test.com"))
                    .fetchOne();

            assertThat(found).isNotNull();
            assertThat(found.getPhoneNumber()).isEqualTo(PLAIN_PHONE);
        }

        @Test
        @DisplayName("phoneNumber가 null인 회원도 QueryDSL로 정상 조회된다")
        void null_phone_member_is_queryable_without_error() {
            buildMemberWithoutPhone("qdsl-null@test.com");
            em.persist(buildMemberWithoutPhone("qdsl-null@test.com"));
            em.flush();
            em.clear();

            QMember m = QMember.member;
            String result = queryFactory
                    .select(m.phoneNumber)
                    .from(m)
                    .where(m.email.eq("qdsl-null@test.com"))
                    .fetchOne();

            assertThat(result).isNull();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  DB 암호화 값의 구조 검증
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("암호화 값 구조 검증")
    class CiphertextStructure {

        @Test
        @DisplayName("DB 암호문을 Base64 디코딩하면 IV(12바이트) + 암호화 데이터 구조다")
        void ciphertext_starts_with_12_byte_iv() {
            persistMember("struct@test.com", PLAIN_PHONE);
            em.flush();

            String raw = jdbcTemplate.queryForObject(
                    "SELECT phone_number FROM member WHERE email = ?",
                    String.class, "struct@test.com");

            byte[] decoded = Base64.getDecoder().decode(raw);
            // IV(12) + ciphertext + GCM_TAG(16) = 12 + plaintext.length + 16
            int expectedMinLength = 12 + PLAIN_PHONE.getBytes().length + 16;
            assertThat(decoded.length).isEqualTo(expectedMinLength);
        }

        @Test
        @DisplayName("DB에 저장된 암호문은 표준 Base64 문자셋만 포함한다")
        void ciphertext_is_valid_base64() {
            persistMember("b64@test.com", PLAIN_PHONE);
            em.flush();

            String raw = jdbcTemplate.queryForObject(
                    "SELECT phone_number FROM member WHERE email = ?",
                    String.class, "b64@test.com");

            assertThat(raw).matches("[A-Za-z0-9+/]+=*");
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  CI 해시 저장 · unique 제약 검증
    // ════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("CI 해시 저장 · unique 제약")
    class CiHashStorage {

        private static final String CI_HASH_A = "a".repeat(64); // 64자 hex 모사
        private static final String CI_HASH_B = "b".repeat(64);

        @Test
        @DisplayName("ciHash를 저장하면 DB ci_hash 컬럼에 그대로 저장된다")
        void ciHash_stored_verbatim_in_db() {
            Member member = buildMemberWithoutPhone("ci-store@test.com");
            em.persist(member);
            member.updateVerificationInfo(PLAIN_PHONE, null, 1995, 1, 1, Gender.MALE, CI_HASH_A);
            em.flush();

            String raw = jdbcTemplate.queryForObject(
                    "SELECT ci_hash FROM member WHERE email = ?",
                    String.class, "ci-store@test.com");

            assertThat(raw).isEqualTo(CI_HASH_A);
        }

        @Test
        @DisplayName("ciHash null이면 DB ci_hash 컬럼도 null로 저장된다")
        void null_ciHash_stored_as_null() {
            Member member = persistMember("ci-null@test.com", PLAIN_PHONE); // ciHash = null
            em.flush();

            String raw = jdbcTemplate.queryForObject(
                    "SELECT ci_hash FROM member WHERE email = ?",
                    String.class, "ci-null@test.com");

            assertThat(raw).isNull();
        }

        @Test
        @DisplayName("서로 다른 ciHash → 두 회원 모두 정상 저장된다")
        void different_ciHash_both_persist_successfully() {
            Member m1 = buildMemberWithoutPhone("ci-diff1@test.com");
            Member m2 = buildMemberWithoutPhone("ci-diff2@test.com");
            em.persist(m1);
            em.persist(m2);
            m1.updateVerificationInfo(PLAIN_PHONE, null, 1990, 1, 1, Gender.MALE, CI_HASH_A);
            m2.updateVerificationInfo(PLAIN_PHONE, null, 1991, 2, 2, Gender.FEMALE, CI_HASH_B);

            assertThatCode(() -> em.flush()).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("동일 ciHash를 두 회원에 저장하면 unique 제약 위반 예외가 발생한다")
        void duplicate_ciHash_violates_unique_constraint() {
            Member m1 = buildMemberWithoutPhone("ci-dup1@test.com");
            em.persist(m1);
            m1.updateVerificationInfo(PLAIN_PHONE, null, 1990, 1, 1, Gender.MALE, CI_HASH_A);
            em.flush();
            em.clear();

            Member m2 = buildMemberWithoutPhone("ci-dup2@test.com");
            em.persist(m2);
            m2.updateVerificationInfo(PLAIN_PHONE, null, 1991, 2, 2, Gender.FEMALE, CI_HASH_A);

            assertThatThrownBy(() -> em.flush())
                    .isInstanceOf(Exception.class);
        }

        @Test
        @DisplayName("ciHash null은 unique 제약 대상이 아니라 — 여러 회원이 null을 가질 수 있다")
        void multiple_null_ciHash_allowed_by_unique_constraint() {
            Member m1 = persistMember("ci-null-a@test.com", PLAIN_PHONE);
            Member m2 = persistMember("ci-null-b@test.com", PLAIN_PHONE);

            assertThatCode(() -> em.flush()).doesNotThrowAnyException();
        }
    }

    // ════════════════════════════════════════════════════════════════════
    //  헬퍼
    // ════════════════════════════════════════════════════════════════════

    private Member persistMember(String email, String phoneNumber) {
        Member member = buildMemberWithoutPhone(email);
        em.persist(member);
        member.updateVerificationInfo(phoneNumber, null, 1995, 6, 10, Gender.MALE, null);
        return member;
    }

    private Member buildMemberWithoutPhone(String email) {
        return Member.builder()
                .email(email)
                .nickName("테스터")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build();
    }
}
