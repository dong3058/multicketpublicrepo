package com.yeogong.demo.payment.adapter;

import com.yeogong.demo.outbox.OutboxEvent;
import com.yeogong.demo.payment.entity.Order;
import com.yeogong.demo.payment.entity.OrderMemberSnapshot;
import com.yeogong.demo.payment.entity.TicketOrderStatus;
import com.yeogong.demo.payment.port.OrderStockPort;
import com.yeogong.demo.ticket.entity.TicketPurChaseLog;
import com.yeogong.demo.userlog.metadata.StringListConverter;
import com.yeogong.demo.util.crypto.PhoneNumberConverter;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * {@link OrderStockPort}의 JDBC 구현 — PostgreSQL의 데이터 변경 CTE(WITH 안의 UPDATE/INSERT ... RETURNING)로 여러 테이블
 * 쓰기를 한 문장에 묶는다.
 *
 * <p>JPA를 거치지 않으므로 엔티티가 하던 일을 여기서 같은 방식으로 한다 — 생성·수정 시각(BaseTime 감사)은 앱 시각
 * {@link LocalDateTime#now()}, 예매자 휴대폰은 {@link PhoneNumberConverter}로 암호화, 스냅샷 장르는
 * {@link StringListConverter}로 JSON 문자열. 엔티티에 컬럼을 더하면 아래 SQL도 같이 고쳐야 한다
 * (StockWriteBehaviorIntegrationTest가 저장된 행을 컬럼 단위로 확인한다).</p>
 */
@Component
@RequiredArgsConstructor
public class OrderStockJdbcAdapter implements OrderStockPort {

    private static final PhoneNumberConverter PHONE = new PhoneNumberConverter();
    private static final StringListConverter STRING_LIST = new StringListConverter();

    /**
     * stock이 0행(재고 부족)이면 이를 FROM으로 읽는 INSERT들도 0행이 돼 아무것도 쓰지 않는다. WITH 안의 데이터 변경
     * 문장은 마지막 SELECT가 읽지 않아도 끝까지 실행된다.
     */
    private static final String INSERT_ORDER_DEDUCTING_STOCK = """
            WITH stock AS (
                UPDATE ticket_date
                   SET amount_left = amount_left - ?
                 WHERE id = ? AND amount_left > 0 AND amount_left >= ?
             RETURNING id
            ), new_order AS (
                INSERT INTO orders (member_id, payment_key, payment_method, performance_id, ticket_date_id, enable_date,
                                    paid_amount, cancel_amount, applied_discount_type, applied_discount_value,
                                    discount_amount, ticket_order_status, paid_at, cancel_at,
                                    ticket_received, buyer_name, buyer_birth_date, buyer_email, buyer_phone_number,
                                    reservation_channel, create_date, update_date)
                SELECT ?, ?, ?, ?, stock.id, ?,
                       ?, ?, ?, ?,
                       ?, ?, ?, ?,
                       ?, ?, ?, ?, ?,
                       ?, ?, ?
                  FROM stock
             RETURNING order_id
            ), snapshot AS (
                INSERT INTO order_member_snapshot (order_id, age, gender, region, genres)
                SELECT order_id, ?, ?, ?, CAST(? AS json)
                  FROM new_order
            ), purchase_log AS (
                INSERT INTO ticket_pur_chase_log (order_order_id, unit_price, ticket_type, count, original_count,
                                                  applied_discount_type, applied_discount_value, applied_discount_name,
                                                  discount_amount)
                SELECT new_order.order_id, item.unit_price, item.ticket_type, item.cnt, item.cnt,
                       item.discount_type, item.discount_value, item.discount_name, item.discount_amount
                  FROM new_order,
                       unnest(CAST(? AS varchar[]), CAST(? AS bigint[]), CAST(? AS bigint[]),
                              CAST(? AS varchar[]), CAST(? AS varchar[]), CAST(? AS varchar[]), CAST(? AS bigint[]))
                           AS item(ticket_type, unit_price, cnt, discount_type, discount_value, discount_name,
                                   discount_amount)
            )
            SELECT order_id FROM new_order
            """;

    /**
     * claimed가 0행(다른 경로가 먼저 상태를 바꿈)이면 나머지가 모두 0행이 된다. restore는 문장 시작 시점의 구매 로그를 읽어
     * zeroed가 0으로 바꾸기 전 수량을 합산한다. 재고 복원 상한은 공연의 활성 시즌이 아니라 회차가 속한
     * 시즌의 좌석 수다 — 시즌마다 좌석 수가 다를 수 있다(TicketDateRepository.increaseAmountLeft와 같은 조건).
     */
    private static final String RELEASE_ORDER = """
            WITH claimed AS (
                UPDATE orders
                   SET ticket_order_status = ?, paid_amount = ?, cancel_amount = ?, cancel_at = ?, update_date = ?
                 WHERE order_id = ? AND ticket_order_status = ?
             RETURNING order_id, ticket_date_id
            ), restore AS (
                SELECT CAST(COALESCE(SUM(l.count), 0) AS bigint) AS qty
                  FROM ticket_pur_chase_log l
                 WHERE l.order_order_id IN (SELECT order_id FROM claimed)
            ), zeroed AS (
                UPDATE ticket_pur_chase_log
                   SET count = 0
                 WHERE order_order_id IN (SELECT order_id FROM claimed)
            ), stock AS (
                UPDATE ticket_date td
                   SET amount_left = td.amount_left + restore.qty
                  FROM claimed, restore
                 WHERE td.id = claimed.ticket_date_id
                   AND restore.qty > 0
                   AND td.amount_left + restore.qty
                       <= (SELECT s.amount FROM performance_season s WHERE s.id = td.season_id)
             RETURNING td.id
            ), outbox AS (
                INSERT INTO outbox_event (event_id, event_type, payload, occurred_at, create_date, update_date)
                SELECT event.event_id, event.event_type, event.payload, event.occurred_at, ?, ?
                  FROM claimed,
                       unnest(CAST(? AS uuid[]), CAST(? AS varchar[]), CAST(? AS text[]), CAST(? AS timestamp[]))
                           AS event(event_id, event_type, payload, occurred_at)
            )
            SELECT (SELECT COUNT(*) FROM claimed) AS claimed,
                   (SELECT qty FROM restore)      AS restored_count,
                   (SELECT COUNT(*) FROM stock)   AS stock_restored
            """;

    private final JdbcTemplate jdbcTemplate;

    @Override
    public Optional<Long> insertOrderDeductingStock(Order order, OrderMemberSnapshot snapshot,
                                                    List<TicketPurChaseLog> logs, long totalCount) {
        if (order.getOrderId() != null) {
            throw new IllegalArgumentException("이미 저장된 주문입니다: " + order.getOrderId());
        }
        LocalDateTime now = LocalDateTime.now();
        List<Long> ids = jdbcTemplate.query(con -> {
            PreparedStatement ps = con.prepareStatement(INSERT_ORDER_DEDUCTING_STOCK);
            int i = 1;
            // stock
            ps.setLong(i++, totalCount);
            ps.setLong(i++, order.getTicketDate().getId());
            ps.setLong(i++, totalCount);
            // new_order
            setLong(ps, i++, order.getMember() != null ? order.getMember().getId() : null);
            ps.setString(i++, order.getPaymentKey());
            ps.setString(i++, order.getPaymentMethod());
            setLong(ps, i++, order.getPerformance() != null ? order.getPerformance().getId() : null);
            setTimestamp(ps, i++, order.getEnableDate());
            setLong(ps, i++, order.getPaidAmount());
            setLong(ps, i++, order.getCancelAmount());
            ps.setString(i++, name(order.getAppliedDiscountType()));
            ps.setString(i++, order.getAppliedDiscountValue());
            setLong(ps, i++, order.getDiscountAmount());
            ps.setString(i++, name(order.getTicketOrderStatus()));
            setTimestamp(ps, i++, order.getPaidAt());
            setTimestamp(ps, i++, order.getCancelAt());
            ps.setObject(i++, order.getTicketReceived(), Types.BOOLEAN);
            ps.setString(i++, order.getBuyerName());
            setDate(ps, i++, order.getBuyerBirthDate());
            ps.setString(i++, order.getBuyerEmail());
            ps.setString(i++, PHONE.convertToDatabaseColumn(order.getBuyerPhoneNumber()));
            ps.setString(i++, name(order.getReservationChannel()));
            setTimestamp(ps, i++, now);
            setTimestamp(ps, i++, now);
            // snapshot
            setLong(ps, i++, snapshot.getAge());
            ps.setString(i++, name(snapshot.getGender()));
            ps.setString(i++, name(snapshot.getRegion()));
            ps.setString(i++, STRING_LIST.convertToDatabaseColumn(snapshot.getGenres()));
            // purchase_log
            ps.setArray(i++, array(con, "varchar", logs.stream().map(TicketPurChaseLog::getTicketType).toArray()));
            ps.setArray(i++, array(con, "bigint", logs.stream().map(TicketPurChaseLog::getUnitPrice).toArray()));
            ps.setArray(i++, array(con, "bigint", logs.stream().map(TicketPurChaseLog::getCount).toArray()));
            ps.setArray(i++, array(con, "varchar", logs.stream().map(l -> name(l.getAppliedDiscountType())).toArray()));
            ps.setArray(i++, array(con, "varchar", logs.stream().map(TicketPurChaseLog::getAppliedDiscountValue).toArray()));
            ps.setArray(i++, array(con, "varchar", logs.stream().map(TicketPurChaseLog::getAppliedDiscountName).toArray()));
            ps.setArray(i, array(con, "bigint", logs.stream().map(TicketPurChaseLog::getDiscountAmount).toArray()));
            return ps;
        }, (rs, rowNum) -> rs.getLong("order_id"));
        return ids.stream().findFirst();
    }

    @Override
    public ReleaseOutcome releaseOrder(Order released, TicketOrderStatus expectedStatus,
                                       List<OutboxEvent> outboxEvents) {
        LocalDateTime now = LocalDateTime.now();
        return jdbcTemplate.query(con -> {
            PreparedStatement ps = con.prepareStatement(RELEASE_ORDER);
            int i = 1;
            // claimed
            ps.setString(i++, name(released.getTicketOrderStatus()));
            setLong(ps, i++, released.getPaidAmount());
            setLong(ps, i++, released.getCancelAmount());
            setTimestamp(ps, i++, released.getCancelAt());
            setTimestamp(ps, i++, now);
            ps.setLong(i++, released.getOrderId());
            ps.setString(i++, name(expectedStatus));
            // outbox
            setTimestamp(ps, i++, now);
            setTimestamp(ps, i++, now);
            ps.setArray(i++, array(con, "uuid", outboxEvents.stream().map(OutboxEvent::getEventId).toArray()));
            ps.setArray(i++, array(con, "varchar", outboxEvents.stream().map(e -> name(e.getEventType())).toArray()));
            ps.setArray(i++, array(con, "text", outboxEvents.stream().map(OutboxEvent::getPayload).toArray()));
            ps.setArray(i, array(con, "timestamp",
                    outboxEvents.stream().map(e -> Timestamp.valueOf(e.getOccurredAt())).toArray()));
            return ps;
        }, (ResultSet rs) -> {
            rs.next();
            return new ReleaseOutcome(rs.getLong("claimed") == 1, rs.getLong("restored_count"),
                    rs.getLong("stock_restored") == 1);
        });
    }

    private static Array array(Connection con, String type, Object[] values) throws SQLException {
        return con.createArrayOf(type, values);
    }

    private static String name(Enum<?> value) {
        return value != null ? value.name() : null;
    }

    private static void setLong(PreparedStatement ps, int index, Long value) throws SQLException {
        ps.setObject(index, value, Types.BIGINT);
    }

    private static void setTimestamp(PreparedStatement ps, int index, LocalDateTime value) throws SQLException {
        ps.setObject(index, value != null ? Timestamp.valueOf(value) : null, Types.TIMESTAMP);
    }

    private static void setDate(PreparedStatement ps, int index, LocalDate value) throws SQLException {
        ps.setObject(index, value != null ? java.sql.Date.valueOf(value) : null, Types.DATE);
    }
}
