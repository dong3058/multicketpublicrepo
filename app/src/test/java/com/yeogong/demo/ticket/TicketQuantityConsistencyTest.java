package com.yeogong.demo.ticket;

import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.dto.Area;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.repository.TicketDateRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 티켓 수량 정합성 통합 테스트 (DB 레벨).
 *
 * <p>원자적 쿼리({@code decreaseAmountLeft} / {@code increaseAmountLeft})가
 * 단건 및 동시 접근 상황에서 총 수량 정합성을 보장하는지 검증한다.</p>
 *
 * <ul>
 *   <li>단건 차감 — 성공/재고 부족/요청 초과 시나리오</li>
 *   <li>단건 복원 — 성공/정원 초과 시나리오</li>
 *   <li>동시성 — N개 스레드 동시 구매, amountLeft ≥ 0 보장 및 정확한 성공 수 검증</li>
 *   <li>동시 구매 + 결제 실패 복원 — 최종 수량이 초기값과 일치함을 검증</li>
 * </ul>
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class TicketQuantityConsistencyTest {

    @Autowired private TicketDateRepository ticketDateRepository;
    @Autowired private TestEntityManager em;
    @Autowired private PlatformTransactionManager txManager;

    private static final long MAX_AMOUNT    = 10L; // TicketAccount.amount (정원)
    private static final long INITIAL_STOCK = 5L;  // 초기 잔여 재고

    /** 각 테스트용 TicketDate ID (트랜잭션별로 독립적으로 생성) */
    private Long ticketDateId;

    /** 비트랜잭션 테스트에서 사용하는 TransactionTemplate (REQUIRES_NEW) */
    private TransactionTemplate txTemplate;

    @BeforeEach
    void setUp() {
        txTemplate = new TransactionTemplate(txManager);
        txTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ── DB 엔티티 생성 헬퍼 ──────────────────────────────────────────

    /**
     * 독립적인 커밋 트랜잭션으로 테스트 데이터를 저장하고 TicketDate ID를 반환한다.
     * (동시성 테스트에서 다른 스레드도 데이터를 볼 수 있도록 커밋 필요)
     */
    private Long persistTicketDate(long amountLeft) {
        return txTemplate.execute(status -> {
            Performance perf = Performance.builder()
                    .title("정합성 테스트 공연")
                    .venue_name("테스트 극장")
                    .start_date(LocalDateTime.now().plusDays(1))
                    .area(Area.SEOUL.getKoreanName())
                    .isOpenRun(false)
                    .build();
            perf.updateTicketAmount(MAX_AMOUNT);
            em.persist(perf);

            TicketDate ticketDate = TicketDate.builder()
                    .performance(perf)
                    .season(seasonOf(perf))
                    .enableDate(LocalDateTime.now().plusDays(7))
                    .amountLeft(amountLeft)
                    .build();
            em.persist(ticketDate);
            em.flush();

            return ticketDate.getId();
        });
    }

    /** 현재 DB amountLeft를 독립 트랜잭션으로 조회 */
    private long readAmountLeft(Long tdId) {
        return txTemplate.execute(status ->
                ticketDateRepository.findById(tdId)
                        .orElseThrow()
                        .getAmountLeft());
    }

    // ════════════════════════════════════════════════════════════════════
    //  단건 차감 테스트 (@Transactional — 자동 롤백)
    // ════════════════════════════════════════════════════════════════════

    @Test
    @Transactional
    @DisplayName("단건 차감 성공 — amountLeft가 qty만큼 정확히 감소")
    void decrease_success_amountLeftDecreasedByQty() {
        // given
        Performance perf = buildPerformance();
        em.persist(perf);
        TicketDate ticketDate = buildTicketDate(perf, INITIAL_STOCK);
        em.persist(ticketDate);
        em.flush();
        em.clear();

        long qty = 2L;

        // when
        int updated = ticketDateRepository.decreaseAmountLeft(ticketDate.getId(), qty);

        // then
        assertThat(updated).isEqualTo(1); // 1행 업데이트 = 성공
        long afterStock = ticketDateRepository.findById(ticketDate.getId())
                .orElseThrow().getAmountLeft();
        assertThat(afterStock).isEqualTo(INITIAL_STOCK - qty);
        assertThat(afterStock).isGreaterThanOrEqualTo(0L); // 절대 음수 불가
    }

    @Test
    @Transactional
    @DisplayName("재고 = 0 일 때 차감 시도 → 0 반환, amountLeft 불변")
    void decrease_zeroStock_returnZeroAndNoChange() {
        // given: amountLeft = 0
        Performance perf = buildPerformance();
        em.persist(perf);
        TicketDate ticketDate = buildTicketDate(perf, 0L);
        em.persist(ticketDate);
        em.flush();
        em.clear();

        // when
        int updated = ticketDateRepository.decreaseAmountLeft(ticketDate.getId(), 1L);

        // then: 업데이트 불가 (amountLeft > 0 조건 불충족)
        assertThat(updated).isEqualTo(0);
        long afterStock = ticketDateRepository.findById(ticketDate.getId())
                .orElseThrow().getAmountLeft();
        assertThat(afterStock).isEqualTo(0L); // 변화 없음
    }

    @Test
    @Transactional
    @DisplayName("요청 수량 > 잔여 재고 → 0 반환, amountLeft 불변 (음수 방지)")
    void decrease_requestExceedsStock_returnZeroAndNoChange() {
        // given: amountLeft = 3, 요청 qty = 5
        Performance perf = buildPerformance();
        em.persist(perf);
        TicketDate ticketDate = buildTicketDate(perf, 3L);
        em.persist(ticketDate);
        em.flush();
        em.clear();

        // when: 재고(3)보다 많은 수량(5) 차감 시도
        int updated = ticketDateRepository.decreaseAmountLeft(ticketDate.getId(), 5L);

        // then: 차감 불가
        assertThat(updated).isEqualTo(0);
        long afterStock = ticketDateRepository.findById(ticketDate.getId())
                .orElseThrow().getAmountLeft();
        assertThat(afterStock).isEqualTo(3L); // 음수로 떨어지지 않음
    }

    // ════════════════════════════════════════════════════════════════════
    //  단건 복원 테스트 (@Transactional — 자동 롤백)
    // ════════════════════════════════════════════════════════════════════

    @Test
    @Transactional
    @DisplayName("단건 복원 성공 — amountLeft가 qty만큼 정확히 증가")
    void increase_success_amountLeftIncreasedByQty() {
        // given: amountLeft = 3 (구매로 차감된 상태), amount = 10
        Performance perf = buildPerformance();
        em.persist(perf);
        TicketDate ticketDate = buildTicketDate(perf, 3L);
        em.persist(ticketDate);
        em.flush();
        em.clear();

        long qty = 2L;

        // when
        int updated = ticketDateRepository.increaseAmountLeft(ticketDate.getId(), qty);

        // then
        assertThat(updated).isEqualTo(1);
        long afterStock = ticketDateRepository.findById(ticketDate.getId())
                .orElseThrow().getAmountLeft();
        assertThat(afterStock).isEqualTo(3L + qty);
        assertThat(afterStock).isLessThanOrEqualTo(MAX_AMOUNT); // 정원 초과 불가
    }

    @Test
    @Transactional
    @DisplayName("복원 시 정원 초과 → 0 반환, amountLeft 불변")
    void increase_exceedsMaxAmount_returnZeroAndNoChange() {
        // given: amountLeft = 9, amount = 10 → 2 복원 시 11 > 10 → 차단
        Performance perf = buildPerformance();
        em.persist(perf);
        TicketDate ticketDate = buildTicketDate(perf, 9L);
        em.persist(ticketDate);
        em.flush();
        em.clear();

        // when: 복원 후 11 > 정원(10)
        int updated = ticketDateRepository.increaseAmountLeft(ticketDate.getId(), 2L);

        // then: 정원 초과 방지
        assertThat(updated).isEqualTo(0);
        long afterStock = ticketDateRepository.findById(ticketDate.getId())
                .orElseThrow().getAmountLeft();
        assertThat(afterStock).isEqualTo(9L);
    }

    // ════════════════════════════════════════════════════════════════════
    //  동시성 테스트 1 — N개 스레드 동시 구매, amountLeft >= 0 보장
    // ════════════════════════════════════════════════════════════════════

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("동시 10개 요청 재고 5 → 정확히 5개만 성공, amountLeft = 0")
    void concurrent_10threads_stock5_exactlyFiveSucceed() throws InterruptedException {
        // given: 재고 5, 스레드 10개가 각각 1장 구매 시도
        final long stock = 5L;
        final int threadCount = 10;
        Long tdId = persistTicketDate(stock);

        CountDownLatch startLatch = new CountDownLatch(1);  // 동시 출발용
        CountDownLatch doneLatch  = new CountDownLatch(threadCount);
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger failCount    = new AtomicInteger(0);

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);

        // when: 모든 스레드 동시 출발
        for (int i = 0; i < threadCount; i++) {
            executor.submit(() -> {
                try {
                    startLatch.await();
                    Integer result = txTemplate.execute(status ->
                            ticketDateRepository.decreaseAmountLeft(tdId, 1L));
                    if (result != null && result == 1) {
                        successCount.incrementAndGet();
                    } else {
                        failCount.incrementAndGet();
                    }
                } catch (Exception e) {
                    failCount.incrementAndGet();
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown(); // 동시 시작
        boolean finished = doneLatch.await(15, TimeUnit.SECONDS);
        executor.shutdown();

        // then
        assertThat(finished).as("모든 스레드가 제한 시간 내 완료되어야 함").isTrue();
        assertThat(successCount.get()).as("성공 수 = 초기 재고").isEqualTo((int) stock);
        assertThat(failCount.get()).as("실패 수 = 스레드 수 - 재고").isEqualTo(threadCount - (int) stock);

        long finalStock = readAmountLeft(tdId);
        assertThat(finalStock).as("최종 재고는 0이어야 함 (모두 소진)").isEqualTo(0L);
        assertThat(finalStock).as("재고는 절대 음수가 될 수 없음").isGreaterThanOrEqualTo(0L);

        // 정리
        txTemplate.execute(status -> { ticketDateRepository.deleteById(tdId); return null; });
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("동시 20개 요청 재고 20 → 전부 성공, amountLeft = 0")
    void concurrent_20threads_stock20_allSucceed() throws InterruptedException {
        // given: 재고와 스레드 수가 같아 모두 성공해야 하는 경계 케이스
        final long stock = 20L;
        final int threadCount = 20;

        // MAX_AMOUNT를 stock에 맞게 조정하여 별도 ticketDate 생성
        Long tdId = txTemplate.execute(status -> {
            Performance perf = buildPerformance();
            perf.updateTicketAmount(stock); // amount = stock = 20
            em.persist(perf);
            TicketDate ticketDate = TicketDate.builder()
                    .performance(perf)
                    .season(seasonOf(perf))
                    .enableDate(LocalDateTime.now().plusDays(7))
                    .amountLeft(stock)
                    .build();
            em.persist(ticketDate);
            em.flush();
            return ticketDate.getId();
        });

        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch  = new CountDownLatch(threadCount);
        AtomicInteger successCount = new AtomicInteger(0);

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        for (int i = 0; i < threadCount; i++) {
            executor.submit(() -> {
                try {
                    startLatch.await();
                    Integer result = txTemplate.execute(s ->
                            ticketDateRepository.decreaseAmountLeft(tdId, 1L));
                    if (result != null && result == 1) successCount.incrementAndGet();
                } catch (Exception ignored) {
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        doneLatch.await(15, TimeUnit.SECONDS);
        executor.shutdown();

        // then
        assertThat(successCount.get()).isEqualTo(threadCount);
        assertThat(readAmountLeft(tdId)).isEqualTo(0L);

        txTemplate.execute(status -> { ticketDateRepository.deleteById(tdId); return null; });
    }

    // ════════════════════════════════════════════════════════════════════
    //  동시성 테스트 2 — 두 서비스(구매 + 결제 실패 복원) 동시 수행
    // ════════════════════════════════════════════════════════════════════

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("동시 구매 후 결제 실패 복원 → 최종 재고 = 초기값 (정합성 보장)")
    void concurrent_purchaseThenRestoreOnFail_finalStockEqualsInitial() throws InterruptedException {
        // given: 재고 5, 5개 구매 후 5개 결제 실패로 전량 복원 → 최종 재고 = 5(초기값)
        final long stock = 5L;
        final int purchaseCount = 5;
        Long tdId = persistTicketDate(stock);

        // Phase 1: 5개 스레드 동시 구매 (모두 성공해야 함)
        CountDownLatch buyLatch  = new CountDownLatch(1);
        CountDownLatch buyDone   = new CountDownLatch(purchaseCount);
        AtomicInteger buySuccess = new AtomicInteger(0);
        List<Long>   purchasedQtys = new java.util.concurrent.CopyOnWriteArrayList<>();

        ExecutorService buyPool = Executors.newFixedThreadPool(purchaseCount);
        for (int i = 0; i < purchaseCount; i++) {
            buyPool.submit(() -> {
                try {
                    buyLatch.await();
                    Integer result = txTemplate.execute(s ->
                            ticketDateRepository.decreaseAmountLeft(tdId, 1L));
                    if (result != null && result == 1) {
                        buySuccess.incrementAndGet();
                        purchasedQtys.add(1L);
                    }
                } catch (Exception ignored) {
                } finally {
                    buyDone.countDown();
                }
            });
        }
        buyLatch.countDown();
        buyDone.await(10, TimeUnit.SECONDS);
        buyPool.shutdown();

        // 구매 후 재고 = 0
        assertThat(readAmountLeft(tdId)).isEqualTo(0L);
        assertThat(buySuccess.get()).isEqualTo(purchaseCount);

        // Phase 2: 구매한 수량만큼 결제 실패로 복원 (각 스레드에서 독립 트랜잭션)
        CountDownLatch restoreLatch = new CountDownLatch(1);
        CountDownLatch restoreDone  = new CountDownLatch(purchaseCount);
        AtomicInteger restoreSuccess = new AtomicInteger(0);

        ExecutorService restorePool = Executors.newFixedThreadPool(purchaseCount);
        for (int i = 0; i < purchaseCount; i++) {
            restorePool.submit(() -> {
                try {
                    restoreLatch.await();
                    // confirmFail 내부의 increaseAmountLeft 시뮬레이션
                    Integer result = txTemplate.execute(s ->
                            ticketDateRepository.increaseAmountLeft(tdId, 1L));
                    if (result != null && result == 1) restoreSuccess.incrementAndGet();
                } catch (Exception ignored) {
                } finally {
                    restoreDone.countDown();
                }
            });
        }
        restoreLatch.countDown();
        restoreDone.await(10, TimeUnit.SECONDS);
        restorePool.shutdown();

        // then: 모두 복원 성공, 최종 재고 = 초기값
        assertThat(restoreSuccess.get()).isEqualTo(purchaseCount);
        long finalStock = readAmountLeft(tdId);
        assertThat(finalStock)
                .as("전량 복원 후 재고는 초기값과 일치해야 함 (정합성 보장)")
                .isEqualTo(stock);
        assertThat(finalStock)
                .as("정원(%d)을 초과할 수 없음", MAX_AMOUNT)
                .isLessThanOrEqualTo(MAX_AMOUNT);

        txTemplate.execute(status -> { ticketDateRepository.deleteById(tdId); return null; });
    }

    // ════════════════════════════════════════════════════════════════════
    //  헬퍼 — 엔티티 빌더 (동일 트랜잭션 내 @Transactional 테스트용)
    // ════════════════════════════════════════════════════════════════════

    // 재고 복원 상한(increaseAmountLeft)은 회차가 속한 시즌의 좌석 수다 — 공연의 ticketAmount로 시즌을 만든다.
    private final java.util.Map<Long, PerformanceSeason> seasons = new java.util.concurrent.ConcurrentHashMap<>();

    private PerformanceSeason seasonOf(Performance perf) {
        return seasons.computeIfAbsent(perf.getId(), id -> em.persist(PerformanceSeason.builder()
                .performance(perf)
                .seasonNo(1)
                .startDate(perf.getStart_date())
                .ticketOpenDate(perf.getStart_date())
                .amount(perf.getTicketAmount())
                .build()));
    }

    private Performance buildPerformance() {
        Performance perf = Performance.builder()
                .title("정합성 테스트 공연")
                .venue_name("테스트 극장")
                .start_date(LocalDateTime.now().plusDays(1))
                .area(Area.SEOUL.getKoreanName())
                .isOpenRun(false)
                .build();
        perf.updateTicketAmount(MAX_AMOUNT);
        return perf;
    }

    private TicketDate buildTicketDate(Performance perf, long amountLeft) {
        return TicketDate.builder()
                .performance(perf)
                .season(seasonOf(perf))
                .enableDate(LocalDateTime.now().plusDays(7))
                .amountLeft(amountLeft)
                .build();
    }
}
