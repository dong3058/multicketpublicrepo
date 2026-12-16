-- liquibase formatted sql

-- changeset dev:001-baseline
-- comment: 전체 스키마 초기 baseline — 이미 존재하는 환경에서도 안전하게 실행됩니다.

-- ── genre ──────────────────────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS genre (
    id         BIGSERIAL   PRIMARY KEY,
    genre_type VARCHAR(50) NOT NULL UNIQUE
);

-- ── member ─────────────────────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS member (
    id               BIGSERIAL    PRIMARY KEY,
    email            VARCHAR(255) UNIQUE,
    password         VARCHAR(255),
    nick_name        VARCHAR(255),
    profile_url      VARCHAR(255),
    gender           VARCHAR(20),
    login_type       VARCHAR(20),
    member_type      VARCHAR(20),
    year             INTEGER,
    month            INTEGER,
    day              INTEGER,
    deleted          BOOLEAN      NOT NULL DEFAULT FALSE,
    last_login_at    TIMESTAMP,
    provider_id      VARCHAR(255),
    email_white_list VARCHAR(30),
    member_status    VARCHAR(20),
    area             VARCHAR(50),
    auth_check       BOOLEAN      NOT NULL DEFAULT FALSE,
    auth_check_at    TIMESTAMP,
    phone_number     VARCHAR(20),
    create_date      TIMESTAMP,
    update_date      TIMESTAMP
);

-- ── performance ─────────────────────────────────────────────────────────────
-- venue_name / start_date / end_date 는 Java 필드명에 이미 언더스코어가 포함되어 동일 컬럼명으로 매핑됩니다.
CREATE TABLE IF NOT EXISTS performance (
    id             BIGSERIAL    PRIMARY KEY,
    kopis_id       VARCHAR(255) UNIQUE,
    title          VARCHAR(255),
    venue_name     VARCHAR(255),
    start_date     TIMESTAMP,
    end_date       TIMESTAMP,
    run_time       VARCHAR(255),
    age_limit      INTEGER,
    poster_url     VARCHAR(255),
    synopsis       TEXT,
    area           VARCHAR(50),
    is_open_run    BOOLEAN      NOT NULL DEFAULT FALSE,
    is_dae_hak_ro  BOOLEAN      NOT NULL DEFAULT FALSE,
    synced_at      TIMESTAMP,
    ticket_link    VARCHAR(255),
    price          BIGINT,
    member_id      BIGINT       REFERENCES member(id),
    deleted        BOOLEAN      NOT NULL DEFAULT FALSE,
    limit_time     INTEGER,
    create_date    TIMESTAMP,
    update_date    TIMESTAMP
);

-- ── oversea_performance ──────────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS oversea_performance (
    id               BIGSERIAL        PRIMARY KEY,
    ticketmaster_id  VARCHAR(255)     NOT NULL UNIQUE,
    name             VARCHAR(255),
    segment_id       VARCHAR(255),
    genre_id         VARCHAR(255),
    url              VARCHAR(1000),
    image_url        VARCHAR(1000),
    please_note      TEXT,
    price_min        DOUBLE PRECISION,
    price_max        DOUBLE PRECISION,
    price_currency   VARCHAR(10),
    city             VARCHAR(255),
    country          VARCHAR(50),
    address          VARCHAR(255),
    start_date       DATE,
    end_date         DATE,
    detail_synced_at TIMESTAMP,
    create_date      TIMESTAMP,
    update_date      TIMESTAMP
);

-- ── genre_association ────────────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS genre_association (
    id             BIGSERIAL PRIMARY KEY,
    genre_id       BIGINT    NOT NULL REFERENCES genre(id),
    performance_id BIGINT    REFERENCES performance(id),
    member_id      BIGINT    REFERENCES member(id)
);

CREATE INDEX IF NOT EXISTS idx_ga_performance ON genre_association (performance_id);
CREATE INDEX IF NOT EXISTS idx_ga_member      ON genre_association (member_id);

-- ── crew_info ────────────────────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS crew_info (
    id             BIGSERIAL    PRIMARY KEY,
    performance_id BIGINT       REFERENCES performance(id),
    name           VARCHAR(255),
    profile_image  VARCHAR(255),
    cast_staff     VARCHAR(30)
);

-- ── ticket_account ───────────────────────────────────────────────────────────
-- amountLeft 는 @Transient 필드이므로 제외합니다.
CREATE TABLE IF NOT EXISTS ticket_account (
    id             BIGSERIAL PRIMARY KEY,
    performance_id BIGINT    REFERENCES performance(id),
    amount         BIGINT,
    deleted        BOOLEAN   NOT NULL DEFAULT FALSE
);

-- ── ticket_info ──────────────────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS ticket_info (
    id                BIGSERIAL   PRIMARY KEY,
    ticket_account_id BIGINT      REFERENCES ticket_account(id),
    ticket_type       VARCHAR(30),
    price             BIGINT
);

-- ── ticket_date ──────────────────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS ticket_date (
    id                BIGSERIAL PRIMARY KEY,
    ticket_account_id BIGINT    REFERENCES ticket_account(id),
    enable_date       TIMESTAMP,
    amount_left       BIGINT
);

-- ── discount ────────────────────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS discount (
    id                BIGSERIAL    PRIMARY KEY,
    ticket_account_id BIGINT       REFERENCES ticket_account(id),
    discount_type     VARCHAR(30),
    discount_value    VARCHAR(255),
    deleted           BOOLEAN      NOT NULL DEFAULT FALSE
);

-- ── orders ──────────────────────────────────────────────────────────────────
-- Order 엔티티의 PK 필드명이 orderId 이므로 네이밍 전략 적용 후 컬럼명은 order_id 입니다.
CREATE TABLE IF NOT EXISTS orders (
    order_id            BIGSERIAL    PRIMARY KEY,
    member_id           BIGINT       REFERENCES member(id),
    payment_key         VARCHAR(255),
    ticket_date_id      BIGINT       REFERENCES ticket_date(id),
    discount_id         BIGINT       REFERENCES discount(id),
    ticket_order_status VARCHAR(20),
    paid_at             TIMESTAMP,
    cancel_at           TIMESTAMP,
    create_date         TIMESTAMP,
    update_date         TIMESTAMP
);

-- ── ticket_pur_chase_log ─────────────────────────────────────────────────────
-- TicketPurChaseLog.order 에 @JoinColumn 이 없으므로 JPA 기본 규칙 적용:
-- FK 컬럼명 = {필드명}_{참조 PK 컬럼명} = order_order_id
-- 컬럼명을 정리하려면 엔티티에 @JoinColumn(name = "order_id") 를 추가하세요.
CREATE TABLE IF NOT EXISTS ticket_pur_chase_log (
    id             BIGSERIAL   PRIMARY KEY,
    order_order_id BIGINT      REFERENCES orders(order_id),
    ticket_info_id BIGINT      REFERENCES ticket_info(id),
    ticket_type    VARCHAR(30),
    count          BIGINT
);

-- ── search_keyword ───────────────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS search_keyword (
    id           BIGSERIAL    PRIMARY KEY,
    keyword_type VARCHAR(30),
    keyword      VARCHAR(255),
    deleted      BOOLEAN      NOT NULL DEFAULT FALSE
);

-- ── s3_file ──────────────────────────────────────────────────────────────────
CREATE TABLE IF NOT EXISTS s3_file (
    id         BIGSERIAL    PRIMARY KEY,
    ref_type   VARCHAR(50),
    key        VARCHAR(255) UNIQUE,
    is_updated BOOLEAN      NOT NULL DEFAULT FALSE,
    deleted    BOOLEAN      NOT NULL DEFAULT FALSE
);

-- ── user_log ─────────────────────────────────────────────────────────────────
-- Member FK 를 제거하고 age / gender / area / genres 를 직접 컬럼으로 저장합니다.
CREATE TABLE IF NOT EXISTS user_log (
    id          BIGSERIAL   PRIMARY KEY,
    age         BIGINT,
    gender      VARCHAR(20),
    area        VARCHAR(50),
    genres      JSON,
    device_type VARCHAR(20),
    ref_type    VARCHAR(50),
    ref_id      BIGINT,
    act_at      TIMESTAMP,
    action_type VARCHAR(50),
    meta_data   JSON
);

-- rollback DROP TABLE IF EXISTS user_log; DROP TABLE IF EXISTS s3_file; DROP TABLE IF EXISTS search_keyword; DROP TABLE IF EXISTS ticket_pur_chase_log; DROP TABLE IF EXISTS orders; DROP TABLE IF EXISTS discount; DROP TABLE IF EXISTS ticket_date; DROP TABLE IF EXISTS ticket_info; DROP TABLE IF EXISTS ticket_account; DROP TABLE IF EXISTS crew_info; DROP INDEX IF EXISTS idx_ga_performance; DROP INDEX IF EXISTS idx_ga_member; DROP TABLE IF EXISTS genre_association; DROP TABLE IF EXISTS oversea_performance; DROP TABLE IF EXISTS performance; DROP TABLE IF EXISTS member; DROP TABLE IF EXISTS genre;
