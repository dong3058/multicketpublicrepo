package com.yeogong.demo.ticket;

import com.yeogong.demo.member.domain.EmailWhiteList;
import com.yeogong.demo.member.domain.Gender;
import com.yeogong.demo.member.domain.LoginType;
import com.yeogong.demo.member.domain.MemberStatus;
import com.yeogong.demo.member.domain.MemberType;
import com.yeogong.demo.member.domain.entity.Member;
import com.yeogong.demo.performance.Performance;
import com.yeogong.demo.performance.dto.Region;
import com.yeogong.demo.performance.entity.PerformanceSeason;
import com.yeogong.demo.performance.service.KopisScheduler;
import com.yeogong.demo.ticket.entity.TicketDate;
import com.yeogong.demo.ticket.entity.TicketInfo;
import com.yeogong.demo.util.jwt.JwtUtility;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 무료 공연 예매 → 취소 예상 금액 조회 → 취소, 요청 1건마다 SQL을 몇 번 보내고 DB 커넥션을 몇 번 빌리는지 실제
 * 필터·AOP·서비스 흐름(MockMvc)으로 고정한다 — k6 혼합 부하(조회 + 예매 흐름)에서 예매 흐름 초당 몇 건이 조회 처리량을
 * 크게 깎았다. 커넥션 풀은 모든 요청이 나눠 쓰므로, 요청 하나가 커넥션을 빌리는 횟수와 문장 수가 곧 처리 한계다.
 *
 * <p>Hibernate 통계는 JdbcTemplate로 보내는 문장(재고 쓰기 CTE)을 세지 못해, DataSource를 감싸 JDBC 단에서 센다.
 * 첫 흐름은 회원 정보 Redis 캐시를 채우는 워밍업이라 두 번째 흐름을 센다.</p>
 *
 * <p>로컬에 Postgres(5432)·Redis(6379)·RabbitMQ(5672)가 떠 있어야 한다.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("무료 예매·취소 — 요청당 SQL·커넥션 횟수")
class PurchaseCancelQueryCountTest {

    /**
     * 커넥션 대여·JDBC 문장 수 카운터. MockMvc는 요청을 테스트 스레드에서 처리하므로 그 스레드의 것만 센다 —
     * outbox 폴링 같은 스케줄러가 다른 스레드에서 빌리는 커넥션은 요청 비용이 아니다.
     */
    static volatile Thread measured;
    static final AtomicInteger CONNECTIONS = new AtomicInteger();
    static final AtomicInteger STATEMENTS = new AtomicInteger();

    @TestConfiguration
    static class CountingDataSourceConfig {
        @Bean
        static BeanPostProcessor countingDataSource() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    if (bean instanceof DataSource ds && !(bean instanceof CountingDataSource)) {
                        return new CountingDataSource(ds);
                    }
                    return bean;
                }
            };
        }
    }

    static class CountingDataSource extends DelegatingDataSource {
        CountingDataSource(DataSource target) {
            super(target);
        }

        @Override
        public Connection getConnection() throws SQLException {
            return count(super.getConnection());
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return count(super.getConnection(username, password));
        }

        private Connection count(Connection target) {
            if (Thread.currentThread() != measured) return target;
            CONNECTIONS.incrementAndGet();
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
                    (proxy, method, args) -> {
                        String name = method.getName();
                        if (Thread.currentThread() == measured && (name.equals("prepareStatement") || name.equals("prepareCall") || name.equals("createStatement"))) {
                            STATEMENTS.incrementAndGet();
                        }
                        try {
                            return method.invoke(target, args);
                        } catch (InvocationTargetException e) {
                            throw e.getTargetException();
                        }
                    });
        }
    }

    record Usage(int connections, int statements) {}

    @Autowired private MockMvc mockMvc;
    @Autowired private EntityManager em;
    @Autowired private TransactionTemplate tx;
    @Autowired private JwtUtility jwtUtility;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;
    @MockBean private KopisScheduler kopisScheduler;

    private Long memberId;
    private Long performanceId;
    private Long ticketDateId;
    private String auth;

    @BeforeEach
    void setUp() {
        Long[] ids = tx.execute(status -> {
            Member member = Member.builder()
                    .email("pcqc-" + UUID.randomUUID() + "@test.com").nickName("측정")
                    .loginType(LoginType.LOCAL).memberType(MemberType.AUDIENCE)
                    .memberStatus(MemberStatus.COMPLETE).emailWhiteList(EmailWhiteList.NONE)
                    .gender(Gender.FEMALE).year(1990).month(3).day(15).build();
            member.updateContactInfo("측정자", "01012345678");
            member.updateGenreAndRegion(List.of(), Region.SEOUL);
            member.updateEmailNotificationEnabled(false);
            em.persist(member);

            LocalDateTime now = LocalDateTime.now();
            LocalDateTime enable = now.plusDays(20);
            Performance p = Performance.builder().title("예매 SQL 측정").venue_name("극장").area("서울특별시")
                    .start_date(now).end_date(enable).isOpenRun(false).price(0L).limitTime(0)
                    .ticketOpenDate(now.minusDays(1)).build();
            em.persist(p);
            PerformanceSeason season = PerformanceSeason.builder().performance(p).seasonNo(1)
                    .startDate(now).endDate(enable).ticketOpenDate(now.minusDays(1)).amount(100L).build();
            em.persist(season);
            p.updateCurrentSeasonId(season.getId());
            em.persist(TicketInfo.builder().season(season).ticketType(TicketType.NORMAL).price(0L).build());
            TicketDate date = TicketDate.builder().season(season).enableDate(enable).amountLeft(100L).build();
            em.persist(date);
            return new Long[]{member.getId(), p.getId(), date.getId()};
        });
        memberId = ids[0];
        performanceId = ids[1];
        ticketDateId = ids[2];
        auth = "Bearer " + jwtUtility.genAccessToken(memberId);
    }

    @AfterEach
    void cleanup() {
        String orders = "SELECT order_id FROM orders WHERE member_id = " + memberId;
        jdbcTemplate.execute("DELETE FROM ticket_pur_chase_log WHERE order_order_id IN (" + orders + ")");
        jdbcTemplate.execute("DELETE FROM order_member_snapshot WHERE order_id IN (" + orders + ")");
        jdbcTemplate.execute("DELETE FROM outbox_event WHERE payload LIKE '%pcqc-%'");
        jdbcTemplate.update("DELETE FROM orders WHERE member_id = ?", memberId);
        jdbcTemplate.update("DELETE FROM ticket_date WHERE season_id IN (SELECT id FROM performance_season WHERE performance_id = ?)", performanceId);
        jdbcTemplate.update("DELETE FROM ticket_info WHERE season_id IN (SELECT id FROM performance_season WHERE performance_id = ?)", performanceId);
        jdbcTemplate.update("UPDATE performance SET current_season_id = NULL WHERE id = ?", performanceId);
        jdbcTemplate.update("DELETE FROM performance_season WHERE performance_id = ?", performanceId);
        jdbcTemplate.update("DELETE FROM performance WHERE id = ?", performanceId);
        jdbcTemplate.update("DELETE FROM member WHERE id = ?", memberId);
    }

    @Test
    @DisplayName("예매·취소 예상 금액·취소 각각의 SQL·커넥션 횟수")
    void freePurchaseCancelFlow() throws Exception {
        flow(); // 워밍업 — 회원 캐시 등

        Usage[] usage = flow();

        System.out.printf("[SQL 측정] 예매 %s / 취소 예상 금액 %s / 취소 %s%n", usage[0], usage[1], usage[2]);
        assertThat(usage[0]).as("예매").isEqualTo(new Usage(PURCHASE_CONNECTIONS, PURCHASE_STATEMENTS));
        assertThat(usage[1]).as("취소 예상 금액").isEqualTo(new Usage(PREVIEW_CONNECTIONS, PREVIEW_STATEMENTS));
        assertThat(usage[2]).as("취소").isEqualTo(new Usage(CANCEL_CONNECTIONS, CANCEL_STATEMENTS));
    }

    // 기대값. 늘어나면 원인을 찾고, 줄였으면 함께 낮춘다.
    // 예매: 회차·공연 조회, 주문·재고·스냅샷·로그를 한 번에 쓰는 문장 등 — 커넥션 3번·SQL 3개.
    // 취소 예상 금액: paymentId→주문 ID, 주문, 구매 로그 — 커넥션 1번·SQL 3개.
    // 취소: paymentId→주문 ID(1) / 상태·취소 가능 검증 한 트랜잭션(주문·구매 로그 2) / 확정 전 조회(주문·회원 2) /
    //       상태 선점·재고 복원(1) — 커넥션 4번·SQL 6개. 예전엔 상태 조회가 따로 트랜잭션을 열어 커넥션 5번·SQL 7개였다.
    static final int PURCHASE_CONNECTIONS = 3;
    static final int PURCHASE_STATEMENTS = 3;
    static final int PREVIEW_CONNECTIONS = 1;
    static final int PREVIEW_STATEMENTS = 3;
    static final int CANCEL_CONNECTIONS = 4;
    static final int CANCEL_STATEMENTS = 6;

    private Usage[] flow() throws Exception {
        reset();
        String body = mockMvc.perform(post("/api/v1/ticket/purchase").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"ticketDateId": %d, "performanceId": %d,
                                 "ticketItems": [{"ticketType": "NORMAL", "count": 1}],
                                 "buyerName": "측정자", "buyerBirthDate": "1995-01-01",
                                 "buyerEmail": "buyer@test.com", "buyerPhoneNumber": "01090001234"}
                                """.formatted(ticketDateId, performanceId)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Usage purchase = snapshot();
        JsonNode json = objectMapper.readTree(body);
        assertThat(json.path("status").asText()).isEqualTo("SUCCESS");
        String paymentId = json.path("paymentId").asText();

        reset();
        mockMvc.perform(get("/api/v1/order/ticket/" + paymentId + "/cancel-amount").header("Authorization", auth))
                .andExpect(status().isOk());
        Usage preview = snapshot();

        reset();
        mockMvc.perform(post("/api/v1/order/ticket/cancel").header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentId\": \"" + paymentId + "\", \"reason\": \"측정\"}"))
                .andExpect(status().isOk());
        Usage cancel = snapshot();
        return new Usage[]{purchase, preview, cancel};
    }

    private static void reset() {
        measured = Thread.currentThread();
        CONNECTIONS.set(0);
        STATEMENTS.set(0);
    }

    private static Usage snapshot() {
        return new Usage(CONNECTIONS.get(), STATEMENTS.get());
    }
}
