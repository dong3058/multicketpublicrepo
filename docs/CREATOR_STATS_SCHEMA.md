# 창작자 통계용 테이블 비정규화 구조

> 파일 위치: `docs/CREATOR_STATS_SCHEMA.md`
> 관련 코드: `com.yeogong.demo.payment.entity.Order`, `com.yeogong.demo.ticket.entity.TicketPurChaseLog`
> 조회 흐름(이 구조를 실제로 쓰는 집계 쿼리 목록)은 `docs/CREATOR_STATS_QUERY_FLOW.md`. 설계 이유는
> 코드가 아니라 `Order.performance`/`Order.enableDate`/`TicketPurChaseLog` 클래스·필드 주석에 있다.

## 개요

| 항목 | 값 |
|---|---|
| 대상 테이블 | `orders`, `ticket_pur_chase_log` |
| 비정규화 지점 ① | `orders.performance_id` — `ticket_date`가 시즌을 거쳐 참조하는 공연과 중복 저장(FK, `ticket_date`엔 `performance_id` 컬럼 없음 — changelog 127) |
| 비정규화 지점 ② | `orders.enable_date` — `ticket_date.enable_date` 구매 시점 스냅샷 |
| 비정규화 지점 ③ | `ticket_pur_chase_log` — `ticket_info` FK 없이 `unit_price`/`ticket_type` 스냅샷 |
| 정합성 근거 | `TicketDate`의 소속 시즌(`season_id`)은 생성 후 불변 → `orders.performance_id`/`ticketDate.getPerformance()`(시즌 경유)가 어긋나지 않음 |

## 1. `orders` — Performance/TicketDate 이중 참조

```
┌─────────────┐
│ Performance │
└──────┬──────┘
       │ id ◀── performance_id ── PerformanceSeason ◀── season_id ── TicketDate(id, enable_date)
       │                                                                    │
       │                                              ticket_date_id(FK, NOT NULL, changelog107)
       │                                                                    │
       ▼                                                                    ▼
orders.performance_id (FK, 중복 저장)                        orders.ticket_date_id / enable_date(스냅샷)
```

| 컬럼 | 비고 |
|---|---|
| `orders.ticket_date_id` | FK `ticket_date(id)`, NOT NULL(107). 주문은 항상 회차에 묶임 |
| `orders.performance_id` | FK `performance(id)`(012 추가). `ticket_date`는 시즌(`season_id`)을 거쳐야 공연을 알 수 있어(`performance_id` 컬럼 없음, changelog 127) 바로 필터링하려고 둔 중복 FK |
| `orders.enable_date` | `ticket_date.enable_date` 구매 시점 스냅샷(024 추가). 회차 일시가 나중에 바뀌어도 주문 당시 값 유지 |
| `orders.member_id` | FK 없음(`NO_CONSTRAINT`, 089에서 제거). 회원 탈퇴 시 `member` 행이 하드 삭제돼도 주문은 남아야 함 |

**관련 컴포넌트**
- `Order.java` — `performance`/`ticketDate`/`enableDate` 세 필드로 위 구조 보유

## 2. `ticket_pur_chase_log` — TicketInfo 미참조 + 수량 스냅샷

```
TicketInfo (ticket_type, price)        ← FK 없음, 구매 시점에만 값 복사
       │
       │ (015에서 ticket_info_id FK 컬럼 자체를 제거)
       ▼
┌─────────────────────────────┐
│ ticket_pur_chase_log         │
│ unit_price     (가격 스냅샷)  │
│ ticket_type    (타입 스냅샷)  │
│ count          (현재 유효수량)│──취소/재고복원 시 0으로 리셋(updateCount)
│ original_count (불변 스냅샷)  │──102 추가, count와 달리 리셋 안 됨(KOPIS 송신 전용)
└──────────────┬───────────────┘
               │ order_order_id (FK)
               ▼
            orders
```

| 컬럼 | 비고 |
|---|---|
| `unit_price`, `ticket_type` | `TicketInfo`가 이후 가격·타입을 바꿔도 과거 매출 집계에 영향 없음 |
| `count` | 재고 복원(취소·결제실패) 시 0으로 리셋 — "지금 유효한 수량" |
| `original_count` | 생성 시점 `count` 스냅샷, 절대 리셋되지 않음(102). `count`를 쓰는 기존 로직과 독립 |

**관련 컴포넌트**
- `TicketPurChaseLog.java` — `updateCount`만 `count`를 바꾸고 `originalCount`는 생성자에서만 설정

## 3. 인덱스

| 테이블 | 인덱스 | 컬럼(INCLUDE) | 용도 | changelog |
|---|---|---|---|---|
| `orders` | `uq_orders_payment_key` | `payment_key` UNIQUE | 웹훅·결제확인 조회 | 108 |
| `orders` | `idx_orders_paid_at` | `paid_at` WHERE NOT NULL | KOPIS 일/월 송신 | 108 |
| `orders` | `idx_orders_cancel_at` | `cancel_at` WHERE NOT NULL | KOPIS 일/월 송신 | 108 |
| `orders` | `idx_orders_performance_status_enable_date` | `(performance_id, ticket_order_status, enable_date)` | 공연+상태+회차일 범위 집계 전반 | 099 |
| `orders` | `idx_orders_ticket_date_member_status` | `(ticket_date_id, member_id, ticket_order_status)` | 회차+회원 구매 조회, 회차 통계 | 099 |
| `orders` | `idx_orders_member_order` | `(member_id, order_id)` | 예매 내역 커서 페이징 | 099 |
| `orders` | `idx_orders_status_create_date` | `(ticket_order_status, create_date)` | 관리자 대시보드 오늘 판매 건수 | 124 |
| `orders` | `idx_orders_ticket_date_status_cover` | `(ticket_date_id, ticket_order_status)` INCLUDE `(order_id, performance_id, paid_at, enable_date)` | 회차별 점유율·추이·D-Day(인덱스 전용 스캔) | 126 |
| `ticket_pur_chase_log` | `idx_ticket_pur_chase_log_order_count` | `(order_order_id)` INCLUDE `(count)` | 주문→로그 조인(인덱스 전용 스캔), 126에서 099의 단일 인덱스 대체 | 126 |

| 제거된 인덱스/제약 | 시점 | 이유 |
|---|---|---|
| `uq_orders_member_ticket_date_active`(087 생성) | 098에서 삭제 | 인당 구매 제한이 "회차당 주문 1건"에서 "회차당 누적 매수"로 바뀜 |
| `orders_member_id_fkey` | 089에서 삭제 | 회원 탈퇴 하드 삭제 후에도 주문 보존 |
| `ticket_pur_chase_log.ticket_info_id` FK 컬럼 | 015에서 삭제 | 스냅샷 전환(§2) |
| `ticket_date`/`ticket_info`/`discount`의 `performance_id` 컬럼·`idx_ticket_date_performance_enable_date` 등 관련 인덱스 | 127에서 삭제 | 비정규화 컬럼 제거(공연 단위 조회는 `season_id` 인덱스 + 시즌 서브쿼리로 대체) |
| `orders.discount_id` FK 컬럼 | 015에서 삭제 | 할인 스냅샷(`applied_discount_*`)으로 전환 |

## 데이터 모델

### `orders`

| 컬럼 | 타입 | 비고 |
|---|---|---|
| `order_id` | BIGSERIAL PK | |
| `member_id` | BIGINT | FK 없음(NO_CONSTRAINT, 089) |
| `payment_key` | VARCHAR(255) | UNIQUE(108) |
| `payment_method` | VARCHAR(50) | 결제 확정 시점 PortOne 응답 라벨 |
| `performance_id` | BIGINT | FK `performance(id)`, 중복 저장(§1) |
| `ticket_date_id` | BIGINT | FK `ticket_date(id)`, NOT NULL(107) |
| `enable_date` | TIMESTAMP | `ticket_date.enable_date` 스냅샷(024) |
| `paid_amount` | BIGINT | |
| `cancel_amount` | BIGINT | 기본 0 |
| `applied_discount_type` | VARCHAR(30) | |
| `applied_discount_value` | VARCHAR(255) | |
| `applied_discount_name` | VARCHAR(50) | 할인 이름 스냅샷(077) |
| `discount_amount` | BIGINT | 실제 할인액(074), 과거 주문은 NULL |
| `ticket_order_status` | VARCHAR(20) | |
| `paid_at` | TIMESTAMP | |
| `cancel_at` | TIMESTAMP | |
| `ticket_received` | BOOLEAN | 기본 false, 불가역(044) |
| `buyer_name` | VARCHAR | (075), 과거 주문 NULL |
| `buyer_birth_date` | DATE | (075) |
| `buyer_email` | VARCHAR | (075) |
| `buyer_phone_number` | VARCHAR | 암호화 저장(075) |
| `reservation_channel` | VARCHAR(10) | (104), 과거 주문 NULL |
| `create_date`, `update_date` | TIMESTAMP | `BaseTime` |

### `ticket_pur_chase_log`

| 컬럼 | 타입 | 비고 |
|---|---|---|
| `id` | BIGSERIAL PK | |
| `order_order_id` | BIGINT | FK `orders(order_id)`. `@JoinColumn` 미지정 → JPA 기본 규칙 컬럼명(001-baseline) |
| `unit_price` | BIGINT | 가격 스냅샷(015), `ticket_info_id` FK 대체 |
| `ticket_type` | VARCHAR(30) | 타입 스냅샷 |
| `count` | BIGINT | 재고 복원 시 0으로 리셋 |
| `original_count` | BIGINT | 생성 시점 불변 스냅샷(102) |

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `payment/entity/Order.java` | `performance`/`ticketDate`/`enableDate` 중복 저장 엔티티 |
| `ticket/entity/TicketPurChaseLog.java` | `unitPrice`/`ticketType`/`originalCount` 스냅샷 엔티티 |
| `ticket/entity/TicketDate.java` | `season`/`enableDate`/`amountLeft` 보유, `getPerformance()`는 시즌 경유 파생값(`performance_id` 컬럼 없음) |
| `payment/repository/OrderAdvanceRepositoryImpl.java` | 이 구조를 활용하는 실제 집계 쿼리(상세 흐름은 `CREATOR_STATS_QUERY_FLOW.md`) |
| `db/changelog/changes/001-baseline.sql` | `orders`/`ticket_pur_chase_log` 최초 테이블 정의 |
| `db/changelog/changes/012-merge-ticket-account-into-performance.sql` | `orders.performance_id` 추가 |
| `db/changelog/changes/015-order-price-snapshot.sql` | 할인·가격 스냅샷 전환, `discount_id`/`ticket_info_id` FK 제거 |
| `db/changelog/changes/024-order-ticket-date-snapshot.sql` | `orders.enable_date` 스냅샷 추가 |
| `db/changelog/changes/089-drop-member-fk-for-withdrawal.sql` | `orders.member_id` FK 제거 |
| `db/changelog/changes/099-add-orders-ticket-date-lookup-indexes.sql` | 공연/회차 단위 조회 인덱스 일괄 추가 |
| `db/changelog/changes/102-ticket-purchase-log-original-count.sql` | `original_count` 추가 |
| `db/changelog/changes/107-orders-ticket-date-not-null.sql` | `ticket_date_id` NOT NULL |
| `db/changelog/changes/108-add-orders-payment-key-unique-and-event-time-indexes.sql` | `payment_key` UNIQUE, `paid_at`/`cancel_at` 부분 인덱스 |
| `db/changelog/changes/124-add-orders-status-create-date-index.sql` | 관리자 대시보드용 `(status, create_date)` 인덱스 |
| `db/changelog/changes/126-add-creator-stats-covering-indexes.sql` | 창작자 통계 커버링 인덱스(인덱스 전용 스캔) |
| `db/changelog/changes/129-drop-ticket-tables-performance-id.sql` | `ticket_date`/`ticket_info`/`discount`의 `performance_id` 컬럼·관련 인덱스 삭제(`orders.performance_id`는 유지) |
| `docs/CREATOR_STATS_QUERY_FLOW.md` | 이 구조를 쓰는 집계 쿼리 호출 흐름 |
