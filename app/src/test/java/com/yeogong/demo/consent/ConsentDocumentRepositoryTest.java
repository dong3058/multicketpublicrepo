package com.yeogong.demo.consent;

import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.consent.ConsentDocument;
import com.yeogong.demo.consent.ConsentType;
import com.yeogong.demo.consent.repository.ConsentDocumentRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@link ConsentDocumentRepository} 실제 쿼리 검증 — task.md 추가 지시 3번/(2차) 1·2번.
 *
 * <p>실 PostgreSQL 사용(Replace.NONE) — {@code @DataJpaTest}는 Redis/RabbitMQ를 띄우지 않으므로
 * Postgres만 켜져 있으면 실행 가능하다.</p>
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
@ActiveProfiles("test")
@DisplayName("ConsentDocumentRepository — 실제 쿼리 검증")
class ConsentDocumentRepositoryTest {

    @Autowired private ConsentDocumentRepository consentDocumentRepository;
    @Autowired private TestEntityManager em;

    @Nested
    @DisplayName("findByTypeAndDeletedFalse — 타입별 현재 버전 조회")
    class FindByTypeAndDeletedFalse {

        @Test
        @DisplayName("타입별로 deleted=false인 현재 버전만 반환하고, 폐기된 과거 버전은 제외한다")
        void returnsOnlyCurrentVersion() {
            ConsentDocument old = em.persistFlushFind(
                    new ConsentDocument(ConsentType.SERVICE_TERMS, "v1 내용", new BigDecimal("1.0")));
            old.markDeleted();
            em.persistAndFlush(old);
            ConsentDocument current = em.persistFlushFind(
                    new ConsentDocument(ConsentType.SERVICE_TERMS, "v2 내용", new BigDecimal("1.1")));
            em.clear();

            Optional<ConsentDocument> result = consentDocumentRepository.findByTypeAndDeletedFalse(ConsentType.SERVICE_TERMS);

            assertThat(result).isPresent();
            assertThat(result.get().getId()).isEqualTo(current.getId());
            assertThat(result.get().getVersion()).isEqualByComparingTo("1.1");
        }

        @Test
        @DisplayName("해당 타입의 문서가 아직 없으면 empty를 반환한다")
        void returnsEmptyWhenNoneRegistered() {
            Optional<ConsentDocument> result = consentDocumentRepository.findByTypeAndDeletedFalse(ConsentType.MARKETING);

            assertThat(result).isEmpty();
        }
    }

    @Nested
    @DisplayName("findAllByDeletedFalse — 공개 목록(현재 버전 전체)")
    class FindAllByDeletedFalse {

        @Test
        @DisplayName("타입마다 현재 버전 하나씩만 모아 반환하고, 폐기된 버전은 섞이지 않는다")
        void returnsOnlyCurrentVersionsAcrossTypes() {
            ConsentDocument oldTerms = em.persistFlushFind(
                    new ConsentDocument(ConsentType.SERVICE_TERMS, "구버전", new BigDecimal("1.0")));
            oldTerms.markDeleted();
            em.persistAndFlush(oldTerms);
            em.persistAndFlush(new ConsentDocument(ConsentType.SERVICE_TERMS, "신버전", new BigDecimal("1.1")));
            em.persistAndFlush(new ConsentDocument(ConsentType.MARKETING, "마케팅 동의", new BigDecimal("1.0")));
            em.clear();

            List<ConsentDocument> result = consentDocumentRepository.findAllByDeletedFalse();

            assertThat(result).hasSize(2);
            assertThat(result).extracting(ConsentDocument::getContent)
                    .containsExactlyInAnyOrder("신버전", "마케팅 동의");
        }
    }

    @Nested
    @DisplayName("findPageByCursor — 관리자단 전체 이력 커서 조회")
    class FindPageByCursor {

        @Test
        @DisplayName("id 내림차순으로 반환하고, cursorId보다 작은 id만 포함한다")
        void returnsDescendingOrderBelowCursor() {
            ConsentDocument first = em.persistFlushFind(
                    new ConsentDocument(ConsentType.SERVICE_TERMS, "1번째", new BigDecimal("1.0")));
            ConsentDocument second = em.persistFlushFind(
                    new ConsentDocument(ConsentType.SERVICE_TERMS, "2번째", new BigDecimal("1.1")));
            ConsentDocument third = em.persistFlushFind(
                    new ConsentDocument(ConsentType.SERVICE_TERMS, "3번째", new BigDecimal("1.2")));
            em.clear();

            // cursor로 third.id를 넘기면(직전 응답의 마지막 id) third보다 작은 id만 나와야 한다.
            List<ConsentDocument> result = consentDocumentRepository
                    .findPageByCursor(third.getId(), PageRequest.of(0, 10));

            assertThat(result).extracting(ConsentDocument::getId)
                    .containsExactly(second.getId(), first.getId());
        }

        @Test
        @DisplayName("Long.MAX_VALUE 커서(첫 페이지)로 조회하면 전체가 최신순으로 나온다")
        void firstPage_returnsAllOrderedByIdDesc() {
            ConsentDocument first = em.persistFlushFind(
                    new ConsentDocument(ConsentType.SERVICE_TERMS, "1번째", new BigDecimal("1.0")));
            ConsentDocument second = em.persistFlushFind(
                    new ConsentDocument(ConsentType.SERVICE_TERMS, "2번째", new BigDecimal("1.1")));
            em.clear();

            List<ConsentDocument> result = consentDocumentRepository
                    .findPageByCursor(Long.MAX_VALUE, PageRequest.of(0, 10));

            assertThat(result).extracting(ConsentDocument::getId)
                    .containsExactly(second.getId(), first.getId());
        }
    }
}
