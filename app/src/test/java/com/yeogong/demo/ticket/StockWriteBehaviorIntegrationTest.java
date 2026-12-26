package com.yeogong.demo.ticket;

import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.repository.PerformanceSeasonRepository;
import com.yeogong.demo.DemoApplication;
import com.yeogong.demo.config.batch.ThreadConfig;
import com.yeogong.demo.config.infra.RedisConfig;
import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.member.repository.MemberRepository;
import com.yeogong.demo.outbox.OutboxEventPublisher;
import com.yeogong.demo.payment.dto.PaymentCancelResult;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.ReservationChannel;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.pending.PendingOrderQueueConsumer;
import com.yeogong.demo.payment.port.PaymentGateway;
import com.yeogong.demo.payment.port.PaymentWebhookVerifier;
import com.yeogong.demo.payment.repository.OrderRepository;
import com.yeogong.demo.payment.service.PaymentTransactionService;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.overseas.repository.OverseaAdvanceRepository;
import com.yeogong.demo.performance.repository.AdvancePerformanceRepository;
import com.yeogong.demo.performance.repository.PerformanceRepository;
import com.yeogong.demo.performance.repository.PerformanceSeasonRepository;
import com.yeogong.demo.performance.service.KopisScheduler;
import com.yeogong.demo.ticket.dto.TicketPurchaseItem;
import com.yeogong.demo.ticket.dto.TicketPurchaseItemV3;
import com.yeogong.demo.ticket.dto.TicketPurchaseRequest;
import com.yeogong.demo.ticket.dto.TicketPurchaseRequestV3;
import com.yeogong.demo.ticket.entity.Discount;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketInfo;
import com.yeogong.demo.ticket.exception.TicketException;
import com.yeogong.demo.ticket.repository.DiscountRepository;
import com.yeogong.demo.ticket.repository.TicketDateRepository;
import com.yeogong.demo.ticket.repository.TicketInfoRepository;
import com.yeogong.demo.ticket.service.TicketOrderTransactionService;
import com.yeogong.demo.util.crypto.PhoneEncryptor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * 재고를 건드리는 쓰기 경로(예매·취소 확정·결제 실패·웹훅 취소·결제대기 정리)가 DB에 무엇을 남기는지를 실제 Postgres에서
 * 행 단위로 확인한다.
 *
 * <p>공개 메서드 시그니처만 쓰고 결과는 테이블을 직접 읽어 확인한다 — 구현(JPA 엔티티 저장이든 SQL 한 문장이든)이 바뀌어도
 * 같은 테스트가 그대로 돌아, 바꾸기 전과 후에 남는 데이터가 같은지를 비교하는 기준이 된다. 알림·메일도 발행기 호출
 * 횟수가 아니라 outbox_event 행으로 센다(테스트용 폴링 스케줄러는 행을 지우지 않고 발행 표시만 한다).</p>
 *
 * <p>로컬에 Postgres(5432)·Redis(6379)가 떠 있어야 한다.</p>
 */
@SpringBootTest(classes = {DemoApplication.class, RedisConfig.class, ThreadConfig.class})
@ActiveProfiles("test")
class StockWriteBehaviorIntegrationTest {

    // PaymentFlowIntegrationTest와 같은 mock 구성 — 같은 스프링 컨텍스트를 재사용한다.
    @MockBean private KopisScheduler kopisScheduler;
    @MockBean private AdvancePerformanceRepository advancePerformanceRepository;
    @MockBean private OverseaAdvanceRepository overseaAdvanceRepository;
    @MockBean private PaymentGateway paymentGateway;
    @MockBean private PaymentWebhookVerifier paymentWebhookVerifier;
    @SpyBean  private OutboxEventPublisher outboxEventPublisher;
    @MockBean private PendingOrderQueueConsumer pendingOrderQueueConsumer;

    @Autowired private TicketOrderTransactionService ticketOrderTransactionService;
    @Autowired private PaymentTransactionService paymentTransactionService;
    @Autowired private MemberRepository memberRepository;
    @Autowired private PerformanceRepository performanceRepository;
    @Autowired private PerformanceSeasonRepository seasonRepository;
    @Autowired private TicketDateRepository ticketDateRepository;
    @Autowired private TicketInfoRepository ticketInfoRepository;
    @Autowired private DiscountRepository discountRepository;
    @Autowired private OrderRepository orderRepository;
    @Autowired private JdbcTemplate jdbc;

    private static final long UNIT_PRICE = 10_000L;
    private static final long TOTAL_SEATS = 10L;

    private final List<Long> memberIds = new ArrayList<>();
    private final List<Long> discountIds = new ArrayList<>();
    private Performance performance;
    private PerformanceSeason season;
    private TicketDate ticketDate;

    @AfterEach
    void tearDown() {
        for (Long memberId : memberIds) {
            List<String> paymentKeys = jdbc.queryForList(
                    "SELECT payment_key FROM orders WHERE member_id = ?", String.class, memberId);
            for (String key : paymentKeys) {
                jdbc.update("DELETE FROM outbox_event WHERE payload LIKE ?", "%" + key + "%");
            }
            jdbc.update("DELETE FROM ticket_pur_chase_log WHERE order_order_id IN (SELECT order_id FROM orders WHERE member_id = ?)", memberId);
            jdbc.update("DELETE FROM order_member_snapshot WHERE order_id IN (SELECT order_id FROM orders WHERE member_id = ?)", memberId);
            jdbc.update("DELETE FROM orders WHERE member_id = ?", memberId);
            String email = jdbc.queryForObject("SELECT email FROM member WHERE id = ?", String.class, memberId);
            jdbc.update("DELETE FROM outbox_event WHERE payload LIKE ?", "%" + email + "%");
        }
        discountIds.forEach(discountRepository::deleteById);
        if (performance != null) {
            jdbc.update("DELETE FROM ticket_info WHERE season_id IN (SELECT id FROM performance_season WHERE performance_id = ?)", performance.getId());
            jdbc.update("DELETE FROM ticket_date WHERE season_id IN (SELECT id FROM performance_season WHERE performance_id = ?)", performance.getId());
            jdbc.update("DELETE FROM performance_season WHERE performance_id = ?", performance.getId());
            performanceRepository.deleteById(performance.getId());
        }
        memberIds.forEach(memberRepository::deleteById);
    }

    // ═══════════════════════════════════════════════════════════════
    // 예매 — createOrderAndDeduct
    // ═══════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("예매")
    class Purchase {

        @Test
        @DisplayName("유료 예매 → 주문·회원 스냅샷·구매 로그가 요청값대로 저장되고 재고가 차감된다")
        void paidPurchase_writesOrderSnapshotLogAndDeducts() {
            givenPerformance(UNIT_PRICE, TOTAL_SEATS);
            Member member = givenMember(true);

            TicketOrderTransactionService.Result result = purchase(member, 2L, null);

            assertThat(result.totalPrice()).isEqualTo(2 * UNIT_PRICE);
            Long orderId = result.order().getOrderId();
            assertThat(orderId).isNotNull();

            Map<String, Object> o = order(orderId);
            assertThat(o.get("member_id")).isEqualTo(member.getId());
            assertThat(o.get("performance_id")).isEqualTo(performance.getId());
            assertThat(o.get("ticket_date_id")).isEqualTo(ticketDate.getId());
            assertThat(o.get("payment_key")).isEqualTo(result.order().getPaymentKey());
            assertThat(o.get("payment_method")).isNull();
            assertThat(o.get("ticket_order_status")).isEqualTo("PENDING");
            assertThat(o.get("paid_amount")).isEqualTo(2 * UNIT_PRICE);
            assertThat(o.get("discount_amount")).isEqualTo(0L);
            assertThat(o.get("cancel_amount")).isEqualTo(0L);
            assertThat(o.get("ticket_received")).isEqualTo(false);
            assertThat(o.get("applied_discount_type")).isNull();
            assertThat(o.get("applied_discount_value")).isNull();
            assertThat(o.get("paid_at")).isNull();
            assertThat(o.get("cancel_at")).isNull();
            assertThat(ts(o, "enable_date")).isEqualTo(ticketDate.getEnableDate().truncatedTo(ChronoUnit.MICROS));
            assertThat(o.get("buyer_name")).isEqualTo("예매자");
            assertThat(o.get("buyer_birth_date")).isEqualTo(java.sql.Date.valueOf(LocalDate.of(2000, 5, 5)));
            assertThat(o.get("buyer_email")).isEqualTo("buyer@test.com");
            // 휴대폰은 암호화돼 저장된다 — 원문이 그대로 남지 않고, 복호화하면 요청값이다.
            assertThat(o.get("buyer_phone_number")).isNotEqualTo("01011112222");
            assertThat(PhoneEncryptor.getInstance().decrypt((String) o.get("buyer_phone_number"))).isEqualTo("01011112222");
            assertThat(o.get("reservation_channel")).isEqualTo("WEB");
            assertThat(o.get("create_date")).isNotNull();
            assertThat(o.get("update_date")).isNotNull();
            // JPA로 다시 읽어도 같은 값이 나온다(변환기 포함).
            Order reloaded = orderRepository.findById(orderId).orElseThrow();
            assertThat(reloaded.getBuyerPhoneNumber()).isEqualTo("01011112222");
            assertThat(reloaded.getEnableDate()).isEqualTo(ticketDate.getEnableDate().truncatedTo(ChronoUnit.MICROS));

            Map<String, Object> snap = jdbc.queryForMap("SELECT * FROM order_member_snapshot WHERE order_id = ?", orderId);
            assertThat(snap.get("gender")).isEqualTo("FEMALE");
            assertThat(snap.get("region")).isEqualTo("SEOUL");
            assertThat(snap.get("age")).isEqualTo(expectedAge(1990, 3, 15));
            assertThat(String.valueOf(snap.get("genres"))).isEqualTo("[]");

            List<Map<String, Object>> logs = logs(orderId);
            assertThat(logs).hasSize(1);
            assertThat(logs.get(0).get("ticket_type")).isEqualTo("NORMAL");
            assertThat(logs.get(0).get("unit_price")).isEqualTo(UNIT_PRICE);
            assertThat(logs.get(0).get("count")).isEqualTo(2L);
            assertThat(logs.get(0).get("original_count")).isEqualTo(2L);

            assertThat(amountLeft()).isEqualTo(TOTAL_SEATS - 2);
        }

        @Test
        @DisplayName("무료 예매 → 저장 시점에 SUCCESS·결제시각이 채워진다")
        void freePurchase_savedAsSuccess() {
            givenPerformance(0L, TOTAL_SEATS);
            Member member = givenMember(true);

            TicketOrderTransactionService.Result result = purchase(member, 1L, null);

            Map<String, Object> o = order(result.order().getOrderId());
            assertThat(result.totalPrice()).isZero();
            assertThat(result.order().getTicketOrderStatus()).isEqualTo(TicketOrderStatus.SUCCESS);
            assertThat(o.get("ticket_order_status")).isEqualTo("SUCCESS");
            assertThat(o.get("paid_amount")).isEqualTo(0L);
            assertThat(o.get("paid_at")).isNotNull();
            assertThat(amountLeft()).isEqualTo(TOTAL_SEATS - 1);
        }

        @Test
        @DisplayName("할인 적용 → 할인 스냅샷·결제 금액·할인액이 저장된다")
        void discountedPurchase_writesDiscountSnapshot() {
            givenPerformance(UNIT_PRICE, TOTAL_SEATS);
            Member member = givenMember(true);
            Discount discount = discountRepository.save(Discount.builder()
                    .season(season).discountName("조기 예매").discountType(DiscountType.PERCENT).discountValue("10")
                    .build());
            discountIds.add(discount.getId());

            TicketOrderTransactionService.Result result = purchase(member, 2L, discount.getId());

            Map<String, Object> o = order(result.order().getOrderId());
            assertThat(o.get("applied_discount_type")).isEqualTo("PERCENT");
            assertThat(o.get("applied_discount_value")).isEqualTo("10");
            // 할인명은 주문이 아니라 구매 로그 행에만 남는다.
            assertThat(logs(result.order().getOrderId())).singleElement()
                    .satisfies(l -> assertThat(l.get("applied_discount_name")).isEqualTo("조기 예매"));
            assertThat(o.get("paid_amount")).isEqualTo(18_000L);
            assertThat(o.get("discount_amount")).isEqualTo(2_000L);
        }

        @Test
        @DisplayName("v3 줄별 할인 → 구매 로그가 줄마다 한 행씩, 각자의 할인 종류·값·이름·금액으로 저장된다")
        void mixedDiscountPurchase_writesDiscountPerLog() {
            givenPerformance(UNIT_PRICE, TOTAL_SEATS);
            Member member = givenMember(true);
            Long studentId = givenDiscount("학생", DiscountType.PERCENT, "10");
            Long earlyId = givenDiscount("조기 예매", DiscountType.FIXED, "3000");

            TicketOrderTransactionService.Result result = purchaseV3(member,
                    itemV3(1L, studentId), itemV3(2L, earlyId), itemV3(1L, null));

            Long orderId = result.order().getOrderId();
            assertThat(logs(orderId))
                    .extracting(l -> l.get("count"), l -> l.get("applied_discount_type"),
                            l -> l.get("applied_discount_value"), l -> l.get("applied_discount_name"),
                            l -> l.get("discount_amount"))
                    // 주문 단위 할인명을 로그 id 순으로 잇기 때문에, id가 요청 줄 순서대로 매겨져야 한다.
                    .containsExactly(
                            tuple(1L, "PERCENT", "10", "학생", 1_000L),
                            tuple(2L, "FIXED", "3000", "조기 예매", 6_000L),
                            tuple(1L, null, null, null, 0L));
            Map<String, Object> o = order(orderId);
            assertThat(o.get("applied_discount_type")).isNull();
            assertThat(o.get("applied_discount_value")).isNull();
            assertThat(o.get("paid_amount")).isEqualTo(33_000L);
            assertThat(o.get("discount_amount")).isEqualTo(7_000L);
            assertThat(amountLeft()).isEqualTo(TOTAL_SEATS - 4);
        }

        @Test
        @DisplayName("재고 부족 → 예외, 주문·스냅샷·구매 로그가 하나도 남지 않고 재고도 그대로")
        void insufficientStock_leavesNothing() {
            givenPerformance(UNIT_PRICE, 1L);
            Member member = givenMember(true);

            assertThatThrownBy(() -> purchase(member, 2L, null))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("잔여 티켓이 부족합니다");

            assertThat(count("SELECT COUNT(*) FROM orders WHERE member_id = ?", member.getId())).isZero();
            assertThat(count("SELECT COUNT(*) FROM order_member_snapshot s JOIN orders o ON o.order_id = s.order_id WHERE o.member_id = ?", member.getId())).isZero();
            assertThat(count("SELECT COUNT(*) FROM ticket_pur_chase_log l JOIN orders o ON o.order_id = l.order_order_id WHERE o.member_id = ?", member.getId())).isZero();
            assertThat(amountLeft()).isEqualTo(1L);
        }

        @Test
        @DisplayName("남은 5석에 서로 다른 회원 12명이 동시에 1매씩 → 정확히 5건 성공, 재고 0, 주문 5건")
        void concurrentPurchases_neverOversell() throws InterruptedException {
            givenPerformance(UNIT_PRICE, 5L);
            int threads = 12;
            List<Member> members = new ArrayList<>();
            for (int i = 0; i < threads; i++) members.add(givenMember(true));

            AtomicInteger success = new AtomicInteger();
            AtomicInteger soldOut = new AtomicInteger();
            List<Throwable> others = new CopyOnWriteArrayList<>();
            CountDownLatch start = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(threads);
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            for (Member m : members) {
                pool.submit(() -> {
                    try {
                        start.await();
                        purchase(m, 1L, null);
                        success.incrementAndGet();
                    } catch (TicketException e) {
                        if (e.getMessage().contains("잔여 티켓이 부족합니다")) soldOut.incrementAndGet();
                        else others.add(e);
                    } catch (Throwable e) {
                        others.add(e);
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
            pool.shutdown();

            assertThat(others).isEmpty();
            assertThat(success.get()).isEqualTo(5);
            assertThat(soldOut.get()).isEqualTo(threads - 5);
            assertThat(amountLeft()).isZero();
            assertThat(count("SELECT COUNT(*) FROM orders WHERE ticket_date_id = ?", ticketDate.getId())).isEqualTo(5);
            assertThat(count("SELECT COUNT(*) FROM ticket_pur_chase_log l JOIN orders o ON o.order_id = l.order_order_id WHERE o.ticket_date_id = ?", ticketDate.getId())).isEqualTo(5);
        }
    }

    // ═══════════════════════════════════════════════════════════════
    // 취소 확정 — confirmCancel
    // ═══════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("취소 확정")
    class ConfirmCancel {

        @Test
        @DisplayName("SUCCESS 주문 취소 → CANCEL·취소시각·환불액·결제액 차감, 구매 로그 0, 재고 복원, 취소 메일 outbox 1건")
        void cancel_writesAllAndRestores() {
            givenPerformance(UNIT_PRICE, TOTAL_SEATS);
            Member member = givenMember(true);
            Long orderId = paidSuccessOrder(member, 2L);
            LocalDateTime cancelledAt = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);

            PaymentCancelResult result = paymentTransactionService.confirmCancel(orderId, cancelledAt, 15_000L);

            assertThat(result.ticketDateId()).isEqualTo(ticketDate.getId());
            assertThat(result.restoredCount()).isEqualTo(2L);
            assertThat(result.order().getTicketOrderStatus()).isEqualTo(TicketOrderStatus.CANCEL);
            Map<String, Object> o = order(orderId);
            assertThat(o.get("ticket_order_status")).isEqualTo("CANCEL");
            assertThat(ts(o, "cancel_at")).isEqualTo(cancelledAt);
            assertThat(o.get("cancel_amount")).isEqualTo(15_000L);
            assertThat(o.get("paid_amount")).isEqualTo(5_000L);
            assertThat(o.get("payment_method")).isEqualTo("카드");
            assertThat(logs(orderId)).allSatisfy(l -> {
                assertThat(l.get("count")).isEqualTo(0L);
                assertThat(l.get("original_count")).isEqualTo(2L);
            });
            assertThat(amountLeft()).isEqualTo(TOTAL_SEATS);
            assertThat(mails(member, "TICKET_CANCEL")).isEqualTo(1);
        }

        @Test
        @DisplayName("이메일 알림을 끈 회원 → 취소는 되고 메일 outbox는 없다")
        void cancel_emailDisabled_noMail() {
            givenPerformance(UNIT_PRICE, TOTAL_SEATS);
            Member member = givenMember(false);
            Long orderId = paidSuccessOrder(member, 1L);

            paymentTransactionService.confirmCancel(orderId, LocalDateTime.now(), UNIT_PRICE);

            assertThat(order(orderId).get("ticket_order_status")).isEqualTo("CANCEL");
            assertThat(mails(member, "TICKET_CANCEL")).isZero();
        }

        @Test
        @DisplayName("이미 취소된 주문을 다시 확정 → 예외, 재고·메일이 두 번 반영되지 않는다")
        void cancelTwice_rejectedAndNotDoubled() {
            givenPerformance(UNIT_PRICE, TOTAL_SEATS);
            Member member = givenMember(true);
            Long orderId = paidSuccessOrder(member, 2L);
            paymentTransactionService.confirmCancel(orderId, LocalDateTime.now(), 2 * UNIT_PRICE);

            assertThatThrownBy(() -> paymentTransactionService.confirmCancel(orderId, LocalDateTime.now(), 2 * UNIT_PRICE))
                    .isInstanceOf(TicketException.class)
                    .hasMessageContaining("주문 상태 불일치");

            assertThat(amountLeft()).isEqualTo(TOTAL_SEATS);
            assertThat(mails(member, "TICKET_CANCEL")).isEqualTo(1);
        }

        @Test
        @DisplayName("재고가 이미 총좌석이면 복원하지 않는다(정원 초과 방지) — 취소 자체는 완료")
        void cancel_stockAlreadyFull_notOverRestored() {
            givenPerformance(UNIT_PRICE, TOTAL_SEATS);
            Member member = givenMember(true);
            Long orderId = paidSuccessOrder(member, 2L);
            jdbc.update("UPDATE ticket_date SET amount_left = ? WHERE id = ?", TOTAL_SEATS, ticketDate.getId());

            paymentTransactionService.confirmCancel(orderId, LocalDateTime.now(), 2 * UNIT_PRICE);

            assertThat(order(orderId).get("ticket_order_status")).isEqualTo("CANCEL");
            assertThat(amountLeft()).isEqualTo(TOTAL_SEATS);
        }

        @Test
        @DisplayName("사용자 취소와 웹훅 취소가 동시에 → 하나만 성공, 재고는 정확히 한 번 복원")
        void concurrentCancelAndWebhook_restoreOnce() throws InterruptedException {
            givenPerformance(UNIT_PRICE, TOTAL_SEATS);
            Member member = givenMember(true);
            Long orderId = paidSuccessOrder(member, 2L);

            AtomicInteger success = new AtomicInteger();
            List<Throwable> failures = new CopyOnWriteArrayList<>();
            CountDownLatch start = new CountDownLatch(1);
            CountDownLatch done = new CountDownLatch(2);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            List<Runnable> jobs = List.of(
                    () -> paymentTransactionService.confirmCancel(orderId, LocalDateTime.now(), 2 * UNIT_PRICE),
                    () -> paymentTransactionService.webhookConfirmCancelAndNotify(orderId, LocalDateTime.now(), 2 * UNIT_PRICE));
            for (Runnable job : jobs) {
                pool.submit(() -> {
                    try {
                        start.await();
                        job.run();
                        success.incrementAndGet();
                    } catch (Throwable e) {
                        failures.add(e);
                    } finally {
                        done.countDown();
                    }
                });
            }
            start.countDown();
            assertThat(done.await(30, TimeUnit.SECONDS)).isTrue();
            pool.shutdown();

            assertThat(success.get()).isEqualTo(1);
            assertThat(failures).hasSize(1).allSatisfy(e -> assertThat(e).isInstanceOf(TicketException.class));
            assertThat(order(orderId).get("ticket_order_status")).isEqualTo("CANCEL");
            assertThat(amountLeft()).isEqualTo(TOTAL_SEATS);
            assertThat(mails(member, "TICKET_CANCEL") + notifications(orderId, "MEMBER_CANCEL")).isEqualTo(1);
        }
    }

    // ═══════════════════════════════════════════════════════════════
    // 결제 실패·웹훅 취소·결제대기 정리
    // ═══════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("결제 실패·웹훅 취소·결제대기 정리")
    class FailAndWebhook {

        @Test
        @DisplayName("confirmFailAndNotify(PENDING) → FAIL·전액 환불 기록, 구매 로그 0, 재고 복원, 결제 실패 알림 1건")
        void confirmFail_writesAndNotifies() {
            givenPerformance(UNIT_PRICE, TOTAL_SEATS);
            Member member = givenMember(true);
            Long orderId = purchase(member, 2L, null).order().getOrderId();

            PaymentCancelResult result = paymentTransactionService.confirmFailAndNotify(orderId);

            assertThat(result.restoredCount()).isEqualTo(2L);
            Map<String, Object> o = order(orderId);
            assertThat(o.get("ticket_order_status")).isEqualTo("FAIL");
            assertThat(o.get("paid_amount")).isEqualTo(0L);
            assertThat(o.get("cancel_amount")).isEqualTo(2 * UNIT_PRICE);
            assertThat(o.get("cancel_at")).isNull();
            assertThat(logs(orderId)).allSatisfy(l -> assertThat(l.get("count")).isEqualTo(0L));
            assertThat(amountLeft()).isEqualTo(TOTAL_SEATS);
            assertThat(notifications(orderId, "PAYMENT_FAIL")).isEqualTo(1);
        }

        @Test
        @DisplayName("confirmFail — SUCCESS 주문은 실패 처리할 수 없다(상태 전이 위반), 아무것도 바뀌지 않는다")
        void confirmFail_onSuccess_rejected() {
            givenPerformance(UNIT_PRICE, TOTAL_SEATS);
            Member member = givenMember(true);
            Long orderId = paidSuccessOrder(member, 2L);

            assertThatThrownBy(() -> paymentTransactionService.confirmFailAndNotify(orderId))
                    .isInstanceOf(RuntimeException.class);

            assertThat(order(orderId).get("ticket_order_status")).isEqualTo("SUCCESS");
            assertThat(amountLeft()).isEqualTo(TOTAL_SEATS - 2);
            assertThat(notifications(orderId, "PAYMENT_FAIL")).isZero();
        }

        @Test
        @DisplayName("webhookConfirmCancelAndNotify(SUCCESS) → CANCEL·실제 취소액 반영, 재고 복원, 회원 취소 알림 1건, 메일 없음")
        void webhookCancel_writesAndNotifies() {
            givenPerformance(UNIT_PRICE, TOTAL_SEATS);
            Member member = givenMember(true);
            Long orderId = paidSuccessOrder(member, 2L);
            LocalDateTime cancelledAt = LocalDateTime.now().truncatedTo(ChronoUnit.MICROS);

            PaymentCancelResult result = paymentTransactionService.webhookConfirmCancelAndNotify(orderId, cancelledAt, 12_345L);

            assertThat(result.restoredCount()).isEqualTo(2L);
            Map<String, Object> o = order(orderId);
            assertThat(o.get("ticket_order_status")).isEqualTo("CANCEL");
            assertThat(ts(o, "cancel_at")).isEqualTo(cancelledAt);
            assertThat(o.get("cancel_amount")).isEqualTo(12_345L);
            assertThat(o.get("paid_amount")).isEqualTo(2 * UNIT_PRICE - 12_345L);
            assertThat(amountLeft()).isEqualTo(TOTAL_SEATS);
            assertThat(notifications(orderId, "MEMBER_CANCEL")).isEqualTo(1);
            assertThat(mails(member, "TICKET_CANCEL")).isZero();
        }

        @Test
        @DisplayName("batchFailIfPending(PENDING) → FAIL·전액 환불 기록, 재고 복원, 결제 실패 알림 1건")
        void batchFail_pending() {
            givenPerformance(UNIT_PRICE, TOTAL_SEATS);
            Member member = givenMember(true);
            Long orderId = purchase(member, 3L, null).order().getOrderId();

            Optional<PaymentCancelResult> result = paymentTransactionService.batchFailIfPending(orderId);

            assertThat(result).isPresent();
            assertThat(result.get().restoredCount()).isEqualTo(3L);
            Map<String, Object> o = order(orderId);
            assertThat(o.get("ticket_order_status")).isEqualTo("FAIL");
            assertThat(o.get("paid_amount")).isEqualTo(0L);
            assertThat(o.get("cancel_amount")).isEqualTo(3 * UNIT_PRICE);
            assertThat(amountLeft()).isEqualTo(TOTAL_SEATS);
            assertThat(notifications(orderId, "PAYMENT_FAIL")).isEqualTo(1);
        }

        @Test
        @DisplayName("batchFailIfPending(SUCCESS) → 빈 값, 상태·재고·알림 모두 그대로")
        void batchFail_notPending_noop() {
            givenPerformance(UNIT_PRICE, TOTAL_SEATS);
            Member member = givenMember(true);
            Long orderId = paidSuccessOrder(member, 2L);

            assertThat(paymentTransactionService.batchFailIfPending(orderId)).isEmpty();

            assertThat(order(orderId).get("ticket_order_status")).isEqualTo("SUCCESS");
            assertThat(amountLeft()).isEqualTo(TOTAL_SEATS - 2);
            assertThat(notifications(orderId, "PAYMENT_FAIL")).isZero();
        }
    }

    // ═══════════════════════════════════════════════════════════════
    //  픽스처·헬퍼
    // ═══════════════════════════════════════════════════════════════

    private void givenPerformance(long unitPrice, long seats) {
        Performance perf = Performance.builder()
                .title("재고 쓰기 동작 테스트 공연")
                .venue_name("테스트 극장")
                .area("서울특별시")
                .start_date(LocalDateTime.now().plusDays(30))
                .build();
        performance = performanceRepository.save(perf);
        // 재고 복원 상한은 회차가 속한 시즌의 좌석 수다.
        season = seasonRepository.save(PerformanceSeason.builder()
                .performance(performance)
                .seasonNo(1)
                .startDate(performance.getStart_date())
                .amount(TOTAL_SEATS)
                .build());
        ticketInfoRepository.save(TicketInfo.builder()
                .season(season).ticketType(TicketType.NORMAL).price(unitPrice).build());
        ticketDate = ticketDateRepository.save(TicketDate.builder()
                .season(season)
                .enableDate(LocalDateTime.now().plusDays(20).withNano(123_456_000))
                .amountLeft(seats)
                .build());
        this.unitPrice = unitPrice;
    }

    private long unitPrice;

    private Member givenMember(boolean emailNotification) {
        Member member = Member.builder()
                .email("stockwrite-" + UUID.randomUUID() + "@example.com")
                .nickName("테스터")
                .loginType(LoginType.LOCAL)
                .memberType(MemberType.AUDIENCE)
                .memberStatus(MemberStatus.COMPLETE)
                .gender(Gender.FEMALE)
                .year(1990).month(3).day(15)
                .build();
        member.updateContactInfo("결제자", "01012345678");
        member.updateGenreAndRegion(List.of(), Region.SEOUL);
        member.updateEmailNotificationEnabled(emailNotification);
        member = memberRepository.save(member);
        memberIds.add(member.getId());
        return member;
    }

    private TicketOrderTransactionService.Result purchase(Member member, long count, Long discountId) {
        TicketPurchaseItem item = new TicketPurchaseItem();
        ReflectionTestUtils.setField(item, "ticketType", TicketType.NORMAL);
        ReflectionTestUtils.setField(item, "count", count);
        TicketPurchaseRequest req = new TicketPurchaseRequest();
        ReflectionTestUtils.setField(req, "ticketDateId", ticketDate.getId());
        ReflectionTestUtils.setField(req, "performanceId", performance.getId());
        ReflectionTestUtils.setField(req, "ticketItems", List.of(item));
        ReflectionTestUtils.setField(req, "discountId", discountId);
        ReflectionTestUtils.setField(req, "buyerName", "예매자");
        ReflectionTestUtils.setField(req, "buyerBirthDate", LocalDate.of(2000, 5, 5));
        ReflectionTestUtils.setField(req, "buyerEmail", "buyer@test.com");
        ReflectionTestUtils.setField(req, "buyerPhoneNumber", "01011112222");
        return ticketOrderTransactionService.createOrderAndDeduct(
                member, ticketDate, performance, Map.of(TicketType.NORMAL, unitPrice), req, ReservationChannel.WEB);
    }

    private Long givenDiscount(String name, DiscountType type, String value) {
        Long id = discountRepository.save(Discount.builder()
                .season(season).discountName(name).discountType(type).discountValue(value).build()).getId();
        discountIds.add(id);
        return id;
    }

    private TicketPurchaseItemV3 itemV3(long count, Long discountId) {
        TicketPurchaseItemV3 item = new TicketPurchaseItemV3();
        ReflectionTestUtils.setField(item, "ticketType", TicketType.NORMAL);
        ReflectionTestUtils.setField(item, "count", count);
        ReflectionTestUtils.setField(item, "discountId", discountId);
        return item;
    }

    private TicketOrderTransactionService.Result purchaseV3(Member member, TicketPurchaseItemV3... items) {
        TicketPurchaseRequestV3 req = new TicketPurchaseRequestV3();
        ReflectionTestUtils.setField(req, "ticketDateId", ticketDate.getId());
        ReflectionTestUtils.setField(req, "performanceId", performance.getId());
        ReflectionTestUtils.setField(req, "ticketItems", List.of(items));
        ReflectionTestUtils.setField(req, "buyerName", "예매자");
        ReflectionTestUtils.setField(req, "buyerBirthDate", LocalDate.of(2000, 5, 5));
        ReflectionTestUtils.setField(req, "buyerEmail", "buyer@test.com");
        ReflectionTestUtils.setField(req, "buyerPhoneNumber", "01011112222");
        return ticketOrderTransactionService.createOrderAndDeduct(
                member, ticketDate, performance, Map.of(TicketType.NORMAL, unitPrice), req, ReservationChannel.WEB);
    }

    /** 유료 예매 후 결제 확정까지 마친 SUCCESS 주문 */
    private Long paidSuccessOrder(Member member, long count) {
        Long orderId = purchase(member, count, null).order().getOrderId();
        paymentTransactionService.confirmSuccess(orderId, member.getId(), LocalDateTime.now(), count * unitPrice, "카드");
        return orderId;
    }

    private Map<String, Object> order(Long orderId) {
        return jdbc.queryForMap("SELECT * FROM orders WHERE order_id = ?", orderId);
    }

    private List<Map<String, Object>> logs(Long orderId) {
        return jdbc.queryForList("SELECT * FROM ticket_pur_chase_log WHERE order_order_id = ? ORDER BY id", orderId);
    }

    private long amountLeft() {
        return jdbc.queryForObject("SELECT amount_left FROM ticket_date WHERE id = ?", Long.class, ticketDate.getId());
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    private int mails(Member member, String mailType) {
        return count("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'TICKET_MAIL' AND payload LIKE ? AND payload LIKE ?",
                "%" + member.getEmail() + "%", "%" + mailType + "%");
    }

    /**
     * TICKET_NOTIFICATION outbox 적재 수를 센다. payload({@link com.yeogong.demo.alarm.event.AlarmNotificationEvent})는
     * 결제수단 키가 아니라 주문 id를 sourceId로, 종류(kind)는 enum명이 아니라 한국어 문구(subject/body)로만 담는다
     * — eventType은 호출부 가독성용 옛 식별자이고 여기서 실제 매칭 문구로 바꾼다.
     */
    private int notifications(Long orderId, String eventType) {
        String action = switch (eventType) {
            case "ACCEPT" -> "구매 완료";
            case "MEMBER_CANCEL" -> "환불";
            case "PAYMENT_FAIL" -> "결제 실패";
            default -> throw new IllegalArgumentException("알 수 없는 알림 종류: " + eventType);
        };
        return count("SELECT COUNT(*) FROM outbox_event WHERE event_type = 'TICKET_NOTIFICATION' AND payload LIKE ? AND payload LIKE ?",
                "%\"sourceId\":" + orderId + "}%", "%" + action + "%");
    }

    private static LocalDateTime ts(Map<String, Object> row, String column) {
        Object v = row.get(column);
        return v == null ? null : ((java.sql.Timestamp) v).toLocalDateTime();
    }

    private static long expectedAge(int year, int month, int day) {
        LocalDate now = LocalDate.now();
        int age = now.getYear() - year;
        if (now.getMonthValue() < month || (now.getMonthValue() == month && now.getDayOfMonth() < day)) age--;
        return age;
    }
}
