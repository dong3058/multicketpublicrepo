package com.yeogong.demo.performance.repository;

import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.genre.GenreAssociation;
import com.yeogong.demo.genre.GenreEntity;
import com.yeogong.demo.genre.GenreRepository;
import com.yeogong.demo.genre.GenreType;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Area;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * PerformanceRepository.findById()가 genreAssociations(및 그 안의 genre)를 fetch join으로
 * 즉시 채워서 반환하는지 검증한다.
 *
 * <p>재현 대상 장애: PerformanceService.getPerformanceDetail()에는 @Transactional이 없고
 * open-in-view: false(application-dev.yaml) 환경이라, 기본 findById()가 반환한 Performance는
 * 메서드가 리턴되는 순간 세션이 이미 닫힌 상태다. genreAssociations가 fetch join 없이 LAZY로
 * 남아 있으면 이후 PerformanceDetail.from()의 performance.getGenreAssociations() 접근에서
 * LazyInitializationException이 난다 (task.md에 기록된 실제 운영 장애). 이를 그대로 재현하기 위해
 * 테스트 메서드 자체를 트랜잭션 밖(Propagation.NOT_SUPPORTED)에서 실행한다 — @DataJpaTest의 기본
 * 트랜잭션 롤백 안에서 검증하면 테스트 자신의 세션이 계속 열려 있어 fetch join 없이도 통과해버려
 * 아무것도 증명하지 못한다.</p>
 */
@DataJpaTest
@org.springframework.test.context.ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(JpaConfig.class)
class PerformanceRepositoryGenreFetchJoinTest {

    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private TestEntityManager em;
    @Autowired private PlatformTransactionManager txManager;
    @Autowired private GenreRepository genreRepository;

    private TransactionTemplate txTemplate;

    @BeforeEach
    void setUp() {
        txTemplate = new TransactionTemplate(txManager);
        txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** 독립적인 커밋 트랜잭션으로 공연 + 장르 연관을 저장한다 (테스트 본문은 트랜잭션 밖에서 조회해야 하므로). */
    private Long persistPerformanceWithGenres(GenreType... genreTypes) {
        return txTemplate.execute(status -> {
            Performance performance = Performance.builder()
                    .title("장르 fetch join 테스트 공연")
                    .venue_name("테스트 극장")
                    .start_date(LocalDateTime.now().plusDays(1))
                    .area(Area.SEOUL.getKoreanName())
                    .isOpenRun(false)
                    .build();
            em.persist(performance);

            for (GenreType type : genreTypes) {
                // Genre는 다른 테스트 클래스·GenreInitializer와 공유하는 고정 카탈로그라, 무조건 persist하면
                // 같은 genre_type을 먼저 만든 쪽과 유니크 제약 충돌이 난다 — 있으면 재사용한다.
                GenreEntity genre = genreRepository.findByGenreType(type).orElseGet(() -> em.persist(GenreEntity.of(type)));
                em.persist(GenreAssociation.forPerformance(performance, genre));
            }
            em.flush();
            return performance.getId();
        });
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("트랜잭션 밖에서 findById로 조회해도 genreAssociations에 LazyInitializationException 없이 접근할 수 있다")
    void findById_outsideTransaction_genreAssociationsAccessibleWithoutLazyException() {
        Long id = persistPerformanceWithGenres(GenreType.MUSICAL, GenreType.PLAY);

        Performance found = performanceRepository.findById(id).orElseThrow();

        assertThatCode(() -> found.getGenreAssociations().stream()
                .map(ga -> ga.getGenre().getGenreType())
                .toList())
                .doesNotThrowAnyException();

        assertThat(found.getGenreAssociations())
                .extracting(ga -> ga.getGenre().getGenreType())
                .containsExactlyInAnyOrder(GenreType.MUSICAL, GenreType.PLAY);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("장르가 없는 공연도 트랜잭션 밖에서 조회 시 빈 리스트로 안전하게 접근된다")
    void findById_outsideTransaction_noGenres_returnsEmptyList() {
        Long id = persistPerformanceWithGenres();

        Performance found = performanceRepository.findById(id).orElseThrow();

        assertThatCode(found::getGenreAssociations).doesNotThrowAnyException();
        assertThat(found.getGenreAssociations()).isEmpty();
    }
}
