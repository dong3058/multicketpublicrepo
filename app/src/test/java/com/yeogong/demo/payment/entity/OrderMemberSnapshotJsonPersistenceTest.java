package com.yeogong.demo.payment.entity;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yeogong.demo.config.infra.JpaConfig;
import com.yeogong.demo.ticket.entity.TicketDate;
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

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * {@code OrderMemberSnapshot.genres}(Postgres {@code json} 컬럼 + {@code StringListConverter} +
 * {@code @JdbcTypeCode(SqlTypes.JSON)})의 실제 read/write를 real Postgres로 검증한다.
 *
 * <p>이 컬럼은 Liquibase가 처음부터 {@code json} 타입으로 선언해뒀는데, 엔티티에
 * {@code @JdbcTypeCode(SqlTypes.JSON)} 힌트 없이 컨버터만 붙이면 Hibernate가 값을 varchar로
 * 바인딩해서 "column ... is of type json but expression is of type character varying"
 * 에러로 INSERT 자체가 실패한다 — 그 회귀를 여기서 잡는다.</p>
 */
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
// Order.buyerPhoneNumber 컨버터가 저장 시 PhoneEncryptor 정적 인스턴스를 쓰므로 슬라이스에 함께 올린다.
@Import({JpaConfig.class, PhoneEncryptor.class})
@ActiveProfiles("test")
@DisplayName("OrderMemberSnapshot.genres JSON 컬럼 read/write 검증")
class OrderMemberSnapshotJsonPersistenceTest {

    @Autowired TestEntityManager em;
    @Autowired JdbcTemplate jdbcTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Nested
    @DisplayName("write — genres 저장")
    class Write {

        @Test
        @DisplayName("genres 리스트를 저장해도 예외 없이 INSERT되고, DB 컬럼에는 유효한 JSON 배열이 들어간다")
        void save_withGenres_insertsValidJsonArray() {
            Order order = persistBareOrder();
            OrderMemberSnapshot snapshot = buildSnapshot(order, List.of("뮤지컬", "연극"));

            assertThatCode(() -> {
                em.persist(snapshot);
                em.flush();
            }).doesNotThrowAnyException();

            String raw = jdbcTemplate.queryForObject(
                    "SELECT genres FROM order_member_snapshot WHERE id = ?", String.class, snapshot.getId());

            assertThat(raw).isNotNull();
            assertThatCode(() -> objectMapper.readTree(raw)).doesNotThrowAnyException();
        }

        @Test
        @DisplayName("genres가 빈 리스트여도 예외 없이 저장된다")
        void save_withEmptyGenres_doesNotThrow() {
            Order order = persistBareOrder();
            OrderMemberSnapshot snapshot = buildSnapshot(order, List.of());

            assertThatCode(() -> {
                em.persist(snapshot);
                em.flush();
            }).doesNotThrowAnyException();
        }
    }

    @Nested
    @DisplayName("read — genres 조회")
    class Read {

        @Test
        @DisplayName("저장한 genres를 em.find()로 다시 읽으면 원래 리스트와 순서·내용이 동일하다")
        void find_returnsOriginalGenresList() {
            Order order = persistBareOrder();
            OrderMemberSnapshot snapshot = buildSnapshot(order, List.of("뮤지컬", "연극", "아동가족극"));
            em.persist(snapshot);
            Long id = snapshot.getId();
            em.flush();
            em.clear();

            OrderMemberSnapshot found = em.find(OrderMemberSnapshot.class, id);

            assertThat(found.getGenres()).containsExactly("뮤지컬", "연극", "아동가족극");
        }

        @Test
        @DisplayName("genres가 null이면 DB에도 null로 저장되고 조회 시에도 null이다")
        void find_withNullGenres_returnsNull() {
            Order order = persistBareOrder();
            OrderMemberSnapshot snapshot = buildSnapshot(order, null);
            em.persist(snapshot);
            Long id = snapshot.getId();
            em.flush();
            em.clear();

            String raw = jdbcTemplate.queryForObject(
                    "SELECT genres FROM order_member_snapshot WHERE id = ?", String.class, id);
            OrderMemberSnapshot found = em.find(OrderMemberSnapshot.class, id);

            assertThat(raw).isNull();
            assertThat(found.getGenres()).isNull();
        }
    }

    // ── helpers ──────────────────────────────────────────────────────

    /**
     * order_id FK만 만족시키는 최소 Order — member_id/performance_id는 nullable이라 비워 두고, ticket_date_id는
     * NOT NULL(changelog 107)이라 공연 없는 최소 회차 하나만 붙인다.
     */
    private Order persistBareOrder() {
        TicketDate ticketDate = em.persist(TicketDate.builder()
                .enableDate(LocalDateTime.of(2026, 1, 1, 19, 0))
                .amountLeft(10L)
                .build());
        Order order = Order.builder()
                .ticketDate(ticketDate)
                .ticketOrderStatus(TicketOrderStatus.PENDING)
                .build();
        em.persist(order);
        return order;
    }

    private OrderMemberSnapshot buildSnapshot(Order order, List<String> genres) {
        OrderMemberSnapshot snapshot = new OrderMemberSnapshot();
        ReflectionTestUtils.setField(snapshot, "order", order);
        ReflectionTestUtils.setField(snapshot, "genres", genres);
        return snapshot;
    }
}
