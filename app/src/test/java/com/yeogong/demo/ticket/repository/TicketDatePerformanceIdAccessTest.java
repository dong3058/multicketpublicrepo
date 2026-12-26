package com.yeogong.demo.ticket.repository;

import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.entity.SeasonFixture;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.util.crypto.OAuthRefreshTokenEncryptor;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * {@code TicketPurchaseService.purchase}는 트랜잭션 밖에서 {@code ticketDate.getPerformance().getId()}로
 * 회차의 소속 공연을 검증한다. 공연은 LAZY인 시즌을 거쳐 찾으므로, {@code findWithPerformanceById}가 시즌·공연을
 * 함께 읽어 세션이 닫힌 뒤에도 LazyInitializationException이 나지 않는지 실제 Hibernate로 확인한다.
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({PhoneEncryptor.class, OAuthRefreshTokenEncryptor.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class TicketDatePerformanceIdAccessTest {

    @Autowired private TicketDateRepository ticketDateRepository;
    @Autowired private PlatformTransactionManager txManager;
    @PersistenceContext private EntityManager entityManager;

    @Test
    @DisplayName("세션이 닫힌 뒤에도 ticketDate.getPerformance().getId()를 읽을 수 있다(findWithPerformanceById)")
    void performanceIdReadableOutsideSession() {
        TransactionTemplate tx = new TransactionTemplate(txManager);
        Long[] ids = new Long[2];
        tx.executeWithoutResult(status -> {
            Performance performance = Performance.builder()
                    .title("회차 소속 검증 테스트 공연")
                    .venue_name("테스트 극장")
                    .area("서울특별시")
                    .build();
            entityManager.persist(performance);
            TicketDate ticketDate = TicketDate.builder()
                    .season(SeasonFixture.persistFirst(entityManager, performance))
                    .enableDate(LocalDateTime.now().plusDays(7))
                    .amountLeft(10L)
                    .build();
            entityManager.persist(ticketDate);
            entityManager.flush();
            ids[0] = performance.getId();
            ids[1] = ticketDate.getId();
        });

        try {
            TicketDate found = ticketDateRepository.findWithPerformanceById(ids[1]).orElseThrow();

            assertThat(found.getPerformance().getId()).isEqualTo(ids[0]);
        } finally {
            tx.executeWithoutResult(status -> {
                entityManager.createQuery("DELETE FROM TicketDate t WHERE t.id = :id").setParameter("id", ids[1]).executeUpdate();
                entityManager.createQuery("DELETE FROM PerformanceSeason s WHERE s.performance.id = :id").setParameter("id", ids[0]).executeUpdate();
                entityManager.createQuery("DELETE FROM Performance p WHERE p.id = :id").setParameter("id", ids[0]).executeUpdate();
            });
        }
    }
}
