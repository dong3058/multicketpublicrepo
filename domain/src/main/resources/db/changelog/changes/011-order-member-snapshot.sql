-- changeset dev:011-create-order-member-snapshot
CREATE TABLE order_member_snapshot (
    id       BIGSERIAL    PRIMARY KEY,
    order_id BIGINT       NOT NULL UNIQUE REFERENCES orders(order_id),
    age      BIGINT,
    gender   VARCHAR(20),
    area     VARCHAR(50),
    genres   JSON
);

-- changeset dev:011-drop-purchase-fields-from-user-log
ALTER TABLE user_log DROP COLUMN IF EXISTS performance_id;
ALTER TABLE user_log DROP COLUMN IF EXISTS enable_date;
