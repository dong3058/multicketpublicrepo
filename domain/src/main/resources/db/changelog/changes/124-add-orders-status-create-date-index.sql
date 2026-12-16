-- liquibase formatted sql

-- changeset yeogong:124-add-orders-status-create-date-index dbms:postgresql
-- comment: 관리자 대시보드의 "오늘 판매 건수"(AdminRepository.getDashboard)는 SUCCESS 주문을 create_date 구간으로 세는데
--          create_date 인덱스가 없어 대시보드를 열 때마다 orders 전체를 읽었다. (상태 =, 생성 시각 구간) 순서의 복합
--          인덱스로 둔다. "WHERE ticket_order_status = 'SUCCESS'" 부분 인덱스는 더 작지만, Hibernate가 상태 값을 바인드
--          파라미터로 보내 서버 측 prepared statement가 일반 실행 계획(generic plan)으로 바뀌면 조건을 증명하지 못해
--          인덱스를 못 쓸 수 있어 택하지 않았다.
CREATE INDEX IF NOT EXISTS idx_orders_status_create_date ON orders (ticket_order_status, create_date);

-- rollback DROP INDEX IF EXISTS idx_orders_status_create_date;
