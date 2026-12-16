package com.yeogong.demo.consent;

import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.consent.ConsentDocument;
import com.yeogong.demo.consent.ConsentType;
import com.yeogong.demo.consent.MemberConsent;
import com.yeogong.demo.consent.repository.ConsentDocumentRepository;
import com.yeogong.demo.consent.repository.MemberConsentRepository;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link MemberConsentRepository} 실제 쿼리 검증 — task.md 추가 지시(2차) 1·2번.
 *
 * <p>가장 핵심적으로 검증하는 것은 {@link MemberConsentRepository#resetAgreedByType}의
 * {@code agreed_at} 보존 여부다 — {@code @Modifying(flushAutomatically = true, clearAutomatically = true)}가
 * 실제로 "먼저 flush → 그다음 벌크 UPDATE" 순서로 동작해, 같은 트랜잭션에서 앞서 변경한 엔티티
 * (예: {@code old.markDeleted()})가 유실되지 않는지도 함께 확인한다.</p>
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({JpaConfig.class, PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@ActiveProfiles("test")
@DisplayName("MemberConsentRepository — 실제 쿼리 검증")
class MemberConsentRepositoryTest {

    @Autowired private MemberConsentRepository memberConsentRepository;
    @Autowired private ConsentDocumentRepository consentDocumentRepository;
    @Autowired private TestEntityManager em;

    private ConsentDocument document;

    @BeforeEach
    void setUp() {
        document = em.persistFlushFind(
                new ConsentDocument(ConsentType.MARKETING, "마케팅 수신 동의 안내", new BigDecimal("1.0")));
    }

    private Member persistMember(String email) {
        return em.persistFlushFind(Member.builder()
                .email(email)
                .nickName("테스트유저")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .emailWhiteList(EmailWhiteList.NONE)
                .build());
    }

    @Nested
    @DisplayName("UNIQUE 제약(member_id, type)")
    class UniqueConstraint {

        @Test
        @DisplayName("같은 회원·같은 타입으로 두 번째 행을 저장하면 제약 위반 예외가 발생한다")
        void duplicateMemberAndType_violatesConstraint() {
            Member member = persistMember("unique@test.com");
            memberConsentRepository.save(new MemberConsent(member, ConsentType.MARKETING, true, document));
            em.flush();

            assertThatThrownBy(() -> {
                memberConsentRepository.save(new MemberConsent(member, ConsentType.MARKETING, false, document));
                em.flush();
            }).isInstanceOf(DataIntegrityViolationException.class);
        }
    }

    @Nested
    @DisplayName("findByMember_IdAndType — upsert 대상 조회")
    class FindByMemberIdAndType {

        @Test
        @DisplayName("존재하면 그 행을 반환한다")
        void returnsExistingRow() {
            Member member = persistMember("find@test.com");
            MemberConsent saved = em.persistFlushFind(new MemberConsent(member, ConsentType.MARKETING, true, document));
            em.clear();

            Optional<MemberConsent> result = memberConsentRepository.findByMember_IdAndType(member.getId(), ConsentType.MARKETING);

            assertThat(result).isPresent();
            assertThat(result.get().getId()).isEqualTo(saved.getId());
        }

        @Test
        @DisplayName("없으면 empty를 반환한다")
        void returnsEmptyWhenAbsent() {
            Member member = persistMember("absent@test.com");

            Optional<MemberConsent> result = memberConsentRepository.findByMember_IdAndType(member.getId(), ConsentType.MARKETING);

            assertThat(result).isEmpty();
        }
    }

    @Nested
    @DisplayName("resetAgreedByType — 문서 교체 시 회원 동의 일괄 초기화")
    class ResetAgreedByType {

        @Test
        @DisplayName("해당 타입에 agreed=true였던 회원만 새 문서로 매핑되고 agreed=false로 바뀌며, agreedAt은 보존된다")
        void resetsOnlyAgreedMembers_preservingAgreedAt() {
            Member agreedMember = persistMember("agreed@test.com");
            Member notAgreedMember = persistMember("not-agreed@test.com");
            MemberConsent agreedRow = em.persistFlushFind(
                    new MemberConsent(agreedMember, ConsentType.MARKETING, true, document));
            em.persistAndFlush(new MemberConsent(notAgreedMember, ConsentType.MARKETING, false, document));
            LocalDateTime agreedAtBefore = agreedRow.getAgreedAt();
            em.clear();

            ConsentDocument newDocument = em.persistFlushFind(
                    new ConsentDocument(ConsentType.MARKETING, "개정된 마케팅 동의 안내", new BigDecimal("1.1")));

            int affected = memberConsentRepository.resetAgreedByType(ConsentType.MARKETING, newDocument);
            em.clear();

            assertThat(affected).isEqualTo(1);

            MemberConsent reloaded = memberConsentRepository.findByMember_IdAndType(agreedMember.getId(), ConsentType.MARKETING).orElseThrow();
            assertThat(reloaded.isAgreed()).isFalse();
            assertThat(reloaded.getDocument().getId()).isEqualTo(newDocument.getId());
            assertThat(reloaded.getAgreedAt()).isEqualTo(agreedAtBefore);

            MemberConsent untouched = memberConsentRepository.findByMember_IdAndType(notAgreedMember.getId(), ConsentType.MARKETING).orElseThrow();
            assertThat(untouched.isAgreed()).isFalse();
            assertThat(untouched.getDocument().getId()).isEqualTo(document.getId());
        }

        @Test
        @DisplayName("다른 타입의 동의는 영향받지 않는다")
        void doesNotAffectOtherTypes() {
            ConsentDocument termsDocument = em.persistFlushFind(
                    new ConsentDocument(ConsentType.SERVICE_TERMS, "이용약관", new BigDecimal("1.0")));
            Member member = persistMember("other-type@test.com");
            em.persistAndFlush(new MemberConsent(member, ConsentType.SERVICE_TERMS, true, termsDocument));
            em.clear();

            ConsentDocument newMarketingDocument = em.persistFlushFind(
                    new ConsentDocument(ConsentType.MARKETING, "새 마케팅 동의 안내", new BigDecimal("1.1")));
            int affected = memberConsentRepository.resetAgreedByType(ConsentType.MARKETING, newMarketingDocument);
            em.clear();

            assertThat(affected).isZero();
            MemberConsent termsConsent = memberConsentRepository.findByMember_IdAndType(member.getId(), ConsentType.SERVICE_TERMS).orElseThrow();
            assertThat(termsConsent.isAgreed()).isTrue();
            assertThat(termsConsent.getDocument().getId()).isEqualTo(termsDocument.getId());
        }
    }

    @Nested
    @DisplayName("findByMember_Id — 회원의 타입별 현재 상태 전체 조회")
    class FindByMemberId {

        @Test
        @DisplayName("회원의 모든 타입별 동의 상태를 document와 함께 반환한다")
        void returnsAllConsentsWithDocument() {
            Member member = persistMember("history@test.com");
            ConsentDocument termsDocument = em.persistFlushFind(
                    new ConsentDocument(ConsentType.SERVICE_TERMS, "이용약관", new BigDecimal("1.0")));
            em.persistAndFlush(new MemberConsent(member, ConsentType.SERVICE_TERMS, true, termsDocument));
            em.persistAndFlush(new MemberConsent(member, ConsentType.MARKETING, false, document));
            em.clear();

            List<MemberConsent> result = memberConsentRepository.findByMember_Id(member.getId());

            assertThat(result).hasSize(2);
            assertThat(result).extracting(mc -> mc.getDocument().getContent())
                    .containsExactlyInAnyOrder("이용약관", "마케팅 수신 동의 안내");
        }
    }
}
