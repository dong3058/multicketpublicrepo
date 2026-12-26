package com.yeogong.demo.config.infra;

import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.repository.PerformanceRepository;
import com.yeogong.demo.util.aop.AopOrder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.Advisor;
import org.springframework.aop.framework.Advised;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.Ordered;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionInterceptor;

import java.util.Arrays;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link TransactionConfig}로 트랜잭션 설정을 직접 선언한 뒤에도(Boot의 트랜잭션 자동 설정 대신) 실제 Postgres에서
 * {@code @Transactional}이 커밋/롤백되는지, 트랜잭션 어드바이저가 {@link AopOrder#TRANSACTION} 순서로 걸리는지 확인한다.
 *
 * <p>테스트 메서드 자체는 트랜잭션 밖(NOT_SUPPORTED)에서 실행해 @DataJpaTest 기본 롤백이 결과를 가리지 않게 하고,
 * 검증은 JdbcTemplate으로 DB를 직접 조회한다. Redis/RabbitMQ 없이 Postgres만 필요하다.</p>
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({TransactionConfig.class, TransactionConfigIntegrationTest.TxProbeService.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DisplayName("TransactionConfig — 실제 DB 커밋/롤백 검증")
class TransactionConfigIntegrationTest {

    @Autowired private TxProbeService txProbeService;
    @Autowired private JdbcTemplate jdbcTemplate;

    private final String title = "tx-probe-" + UUID.randomUUID();

    @AfterEach
    void cleanup() {
        jdbcTemplate.update("DELETE FROM performance WHERE title = ?", title);
    }

    @Test
    @DisplayName("@Transactional 메서드가 정상 종료하면 커밋된다")
    void commit() {
        txProbeService.save(title);

        assertThat(countByTitle()).isEqualTo(1);
    }

    @Test
    @DisplayName("@Transactional 메서드에서 런타임 예외가 나면 저장한 행이 롤백된다")
    void rollback() {
        assertThatThrownBy(() -> txProbeService.saveAndFail(title))
                .isInstanceOf(IllegalStateException.class);

        assertThat(countByTitle()).isZero();
    }

    @Test
    @DisplayName("트랜잭션 어드바이저가 AopOrder.TRANSACTION 순서로 프록시에 걸려 있다")
    void transactionAdvisorOrder() {
        Advisor txAdvisor = Arrays.stream(((Advised) txProbeService).getAdvisors())
                .filter(advisor -> advisor.getAdvice() instanceof TransactionInterceptor)
                .findFirst()
                .orElseThrow();

        assertThat(((Ordered) txAdvisor).getOrder()).isEqualTo(AopOrder.TRANSACTION);
    }

    private long countByTitle() {
        Long count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM performance WHERE title = ?", Long.class, title);
        return count == null ? 0 : count;
    }

    @Service
    static class TxProbeService {

        private final PerformanceRepository performanceRepository;

        TxProbeService(PerformanceRepository performanceRepository) {
            this.performanceRepository = performanceRepository;
        }

        @Transactional
        public void save(String title) {
            performanceRepository.save(Performance.builder().title(title).area("서울특별시").build());
        }

        @Transactional
        public void saveAndFail(String title) {
            performanceRepository.saveAndFlush(Performance.builder().title(title).area("서울특별시").build());
            throw new IllegalStateException("롤백 확인용 예외");
        }
    }
}
