-- liquibase formatted sql

-- changeset yeogong:099-add-orders-ticket-date-lookup-indexes dbms:postgresql
-- comment: Postgres는 FK 컬럼에 인덱스를 자동으로 만들지 않아 orders.performance_id, orders.ticket_date_id,
--          ticket_date.performance_id, ticket_pur_chase_log.order_order_id에 인덱스가 없었다. 공연·회차 단위
--          조회(정산 후보 배치, 창작자 예매자 목록, 회차별 통계, 오픈런 회차 생성)와 구매 시 인당 누적 매수 조회가
--          매번 테이블 전체를 읽던 것을 인덱스 범위 조회로 바꾼다.
--          - orders(performance_id, ticket_order_status, enable_date): 공연 + 상태 IN + 회차일 범위/GROUP BY.
--            정산 후보 집계 2종, 예매 추이·D-day, 회차 금액 합계, 예매자 목록·CSV 반출이 쓴다.
--          - orders(ticket_date_id, member_id, ticket_order_status): 098에서 지운 부분 유니크
--            (member_id, ticket_date_id, ticket_order_status)가 맡던 구매 경로 조회
--            (TicketPurChaseLogRepository.sumCountByMemberAndTicketDateAndStatusIn — 회원 + 회차 + 상태 IN)와,
--            회차 + 상태로 찾는 통계 조회(getSessionOccupancy, getSessionStatistics/SeatStatistics,
--            countByTicketDateIdInAndStatusIn, unlinkTicketDateByIds)를 인덱스 하나로 함께 받는다. 회차 + 상태
--            전용 인덱스를 따로 두면 통계 쪽은 조금 더 작고 빠르지만, 구매 조회가 인기 회차의 주문을 전부 훑게 돼
--            주문 수에 비례해 느려진다(회원 단위 락을 잡은 채 실행되는 쿼리라 그 시간이 락 대기로 이어진다).
--            ticket_date를 지울 때 orders 쪽 외래키 검사도 이 인덱스를 탄다(오픈런 회차 삭제 배치).
--          - ticket_date(performance_id, enable_date): TicketDateRepository의 공연 + 회차일 범위 조회 전반.
--            findByPerformanceIdAndEnableDate가 Optional을 돌려주지만 기존 데이터의 중복 여부를 확인하지
--            않았으므로 UNIQUE로 만들지 않는다.
--          - ticket_pur_chase_log(order_order_id): log → orders 조인. @JoinColumn이 없어 JPA 기본 규칙의
--            컬럼명(order_order_id)을 그대로 쓴다(001-baseline 주석 참고).
CREATE INDEX IF NOT EXISTS idx_orders_performance_status_enable_date
    ON orders (performance_id, ticket_order_status, enable_date);

CREATE INDEX IF NOT EXISTS idx_orders_ticket_date_member_status
    ON orders (ticket_date_id, member_id, ticket_order_status);

CREATE INDEX IF NOT EXISTS idx_ticket_date_performance_enable_date
    ON ticket_date (performance_id, enable_date);

CREATE INDEX IF NOT EXISTS idx_ticket_pur_chase_log_order
    ON ticket_pur_chase_log (order_order_id);

-- 공연을 참조하는 자식 테이블의 외래키 컬럼(performance_id). 공연 목록·상세·예매 화면이 자식 테이블 전체를
-- 읽었다. Performance.crewInfos는 EAGER라 공연을 읽을 때마다 crew_info를 함께 읽는다. 오픈런 전용 테이블
-- (open_run_schedule, *_change)은 크기가 작고 배치에서만 읽어 이번에는 제외한다.
CREATE INDEX IF NOT EXISTS idx_crew_info_performance ON crew_info (performance_id);
CREATE INDEX IF NOT EXISTS idx_ticket_info_performance ON ticket_info (performance_id);
CREATE INDEX IF NOT EXISTS idx_discount_performance ON discount (performance_id);

-- 회원·창작자 기준 조회. 복합 인덱스 끝의 order_id / id는 PK를 대신하려는 것이 아니라, 키셋 페이지네이션
-- (WHERE ... AND id > :cursor ORDER BY id LIMIT 11)이 정렬 없이 앞에서부터 읽고 멈추게 하기 위한 것이다.
--   - orders(member_id, order_id): 예매 내역 getOrderList, 관리자 회원 주문 목록, findLastEnableDateByMemberId.
--     098 이후 이 조회들은 위 (ticket_date_id, member_id, ...)의 두 번째 컬럼으로 인덱스 전체를 훑고 있었다.
--     상태까지 넣은 (member_id, ticket_order_status, order_id)도 비교했지만 차이가 작고 더 커서 2컬럼으로 둔다.
--   - performance(member_id, id): 창작자 공연 목록과 창작자 기준 예매·회차 조회. deleted 조건이 없는 창작자
--     쿼리도 있어 WHERE deleted = false 부분 인덱스로 만들지 않는다(크기 차이도 거의 없다).
CREATE INDEX IF NOT EXISTS idx_orders_member_order ON orders (member_id, order_id);
CREATE INDEX IF NOT EXISTS idx_performance_member ON performance (member_id, id);

-- 같은 컬럼으로 시작하는 유니크 제약과 겹쳐 쓸 이유가 없는 단일 컬럼 인덱스. 유니크 제약 자체는 그대로 둔다.
--   idx_favorite_member_id       ↔ uq_favorite_member_ref (member_id, ref_id, performance_type)
--   idx_block_member_id          ↔ uq_block_member_performance (member_id, performance_id)
--   idx_member_consent_member_id ↔ uq_member_consent_member_type (member_id, type)
DROP INDEX IF EXISTS idx_favorite_member_id;
DROP INDEX IF EXISTS idx_block_member_id;
DROP INDEX IF EXISTS idx_member_consent_member_id;

-- rollback CREATE INDEX IF NOT EXISTS idx_member_consent_member_id ON member_consent (member_id);
-- rollback CREATE INDEX IF NOT EXISTS idx_block_member_id ON block (member_id);
-- rollback CREATE INDEX IF NOT EXISTS idx_favorite_member_id ON favorite (member_id);
-- rollback DROP INDEX IF EXISTS idx_performance_member;
-- rollback DROP INDEX IF EXISTS idx_orders_member_order;
-- rollback DROP INDEX IF EXISTS idx_discount_performance;
-- rollback DROP INDEX IF EXISTS idx_ticket_info_performance;
-- rollback DROP INDEX IF EXISTS idx_crew_info_performance;
-- rollback DROP INDEX IF EXISTS idx_ticket_pur_chase_log_order;
-- rollback DROP INDEX IF EXISTS idx_ticket_date_performance_enable_date;
-- rollback DROP INDEX IF EXISTS idx_orders_ticket_date_member_status;
-- rollback DROP INDEX IF EXISTS idx_orders_performance_status_enable_date;
