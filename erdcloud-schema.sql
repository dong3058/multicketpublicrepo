-- ERDCloud import용 DDL
-- 모든 Liquibase 마이그레이션(001~025) 적용 후 최종 스키마
-- ERDCloud > 새 ERD 만들기 > Import DDL 에 이 파일 내용을 붙여넣으세요.

CREATE TABLE genre (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    genre_type VARCHAR(50)  NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uq_genre_type (genre_type)
);

CREATE TABLE member (
    id               BIGINT       NOT NULL AUTO_INCREMENT,
    email            VARCHAR(255),
    password         VARCHAR(255),
    nick_name        VARCHAR(255),
    profile_url      VARCHAR(255),
    gender           VARCHAR(20),
    login_type       VARCHAR(20),
    member_type      VARCHAR(20),
    year             INT,
    month            INT,
    day              INT,
    deleted          TINYINT(1)   NOT NULL DEFAULT 0,
    last_login_at    DATETIME,
    provider_id      VARCHAR(255),
    email_white_list VARCHAR(30),
    member_status    VARCHAR(20),
    area             VARCHAR(50),
    auth_check       TINYINT(1)   NOT NULL DEFAULT 0,
    auth_check_at    DATETIME,
    phone_number     VARCHAR(20),
    ci_hash          VARCHAR(64),
    create_date      DATETIME,
    update_date      DATETIME,
    PRIMARY KEY (id),
    UNIQUE KEY uq_member_email (email),
    UNIQUE KEY uq_member_ci_hash (ci_hash)
);

CREATE TABLE business_auth (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    b_no          VARCHAR(10)  NOT NULL,
    start_dt      VARCHAR(8)   NOT NULL,
    p_nm          VARCHAR(100) NOT NULL,
    admin_checked TINYINT(1)   NOT NULL DEFAULT 0,
    deleted       TINYINT(1)   NOT NULL DEFAULT 0,
    member_id     BIGINT       NOT NULL,
    create_date   DATETIME,
    update_date   DATETIME,
    PRIMARY KEY (id),
    UNIQUE KEY uq_business_auth_b_no (b_no),
    CONSTRAINT fk_business_auth_member FOREIGN KEY (member_id) REFERENCES member (id)
);

CREATE TABLE performance (
    id                       BIGINT       NOT NULL AUTO_INCREMENT,
    kopis_id                 VARCHAR(255),
    title                    VARCHAR(255),
    venue_name               VARCHAR(255),
    start_date               DATETIME,
    end_date                 DATETIME,
    run_time                 VARCHAR(255),
    age_limit                INT,
    poster_url               VARCHAR(255),
    synopsis                 TEXT,
    area                     VARCHAR(50),
    region                   VARCHAR(20),
    is_open_run              TINYINT(1)   NOT NULL DEFAULT 0,
    is_dae_hak_ro            TINYINT(1)   NOT NULL DEFAULT 0,
    synced_at                DATETIME,
    ticket_link              VARCHAR(255),
    price                    BIGINT,
    member_id                BIGINT,
    deleted                  TINYINT(1)   NOT NULL DEFAULT 0,
    limit_time               INT,
    ticket_amount            BIGINT,
    performance_days         INT,
    inquiry_number           VARCHAR(255),
    max_reservation_per_person INT,
    is_affiliated            TINYINT(1)   NOT NULL DEFAULT 0,
    create_date              DATETIME,
    update_date              DATETIME,
    PRIMARY KEY (id),
    UNIQUE KEY uq_performance_kopis_id (kopis_id),
    CONSTRAINT fk_performance_member FOREIGN KEY (member_id) REFERENCES member (id)
);

CREATE TABLE oversea_performance (
    id               BIGINT           NOT NULL AUTO_INCREMENT,
    ticketmaster_id  VARCHAR(255)     NOT NULL,
    name             VARCHAR(255),
    segment_id       VARCHAR(255),
    genre_id         VARCHAR(255),
    url              VARCHAR(1000),
    image_url        VARCHAR(1000),
    please_note      TEXT,
    price_min        DOUBLE,
    price_max        DOUBLE,
    price_currency   VARCHAR(10),
    city             VARCHAR(255),
    country          VARCHAR(50),
    country_tag      VARCHAR(20),
    address          VARCHAR(255),
    start_date       DATE,
    end_date         DATE,
    detail_synced_at DATETIME,
    create_date      DATETIME,
    update_date      DATETIME,
    PRIMARY KEY (id),
    UNIQUE KEY uq_oversea_ticketmaster_id (ticketmaster_id)
);

CREATE TABLE genre_association (
    id             BIGINT NOT NULL AUTO_INCREMENT,
    genre_id       BIGINT NOT NULL,
    performance_id BIGINT,
    member_id      BIGINT,
    PRIMARY KEY (id),
    CONSTRAINT fk_ga_genre       FOREIGN KEY (genre_id)       REFERENCES genre (id),
    CONSTRAINT fk_ga_performance FOREIGN KEY (performance_id) REFERENCES performance (id),
    CONSTRAINT fk_ga_member      FOREIGN KEY (member_id)      REFERENCES member (id)
);

CREATE TABLE crew_info (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    performance_id BIGINT,
    name           VARCHAR(255),
    profile_image  VARCHAR(255),
    cast_staff     VARCHAR(30),
    PRIMARY KEY (id),
    CONSTRAINT fk_crew_info_performance FOREIGN KEY (performance_id) REFERENCES performance (id)
);

CREATE TABLE open_run_schedule (
    id             BIGINT    NOT NULL AUTO_INCREMENT,
    performance_id BIGINT    NOT NULL,
    day_mask       INT       NOT NULL,
    start_time     TIME      NOT NULL,
    deleted        TINYINT(1) NOT NULL DEFAULT 0,
    create_date    DATETIME,
    update_date    DATETIME,
    PRIMARY KEY (id),
    CONSTRAINT fk_open_run_performance FOREIGN KEY (performance_id) REFERENCES performance (id)
);

CREATE TABLE ticket_date (
    id             BIGINT   NOT NULL AUTO_INCREMENT,
    performance_id BIGINT,
    enable_date    DATETIME,
    amount_left    BIGINT,
    deleted        TINYINT(1) NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT fk_ticket_date_performance FOREIGN KEY (performance_id) REFERENCES performance (id)
);

CREATE TABLE ticket_info (
    id             BIGINT      NOT NULL AUTO_INCREMENT,
    performance_id BIGINT,
    ticket_type    VARCHAR(30),
    price          BIGINT,
    deleted        TINYINT(1) NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT fk_ticket_info_performance FOREIGN KEY (performance_id) REFERENCES performance (id)
);

CREATE TABLE discount (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    performance_id BIGINT,
    discount_type  VARCHAR(30),
    discount_value VARCHAR(255),
    deleted        TINYINT(1)   NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    CONSTRAINT fk_discount_performance FOREIGN KEY (performance_id) REFERENCES performance (id)
);

CREATE TABLE orders (
    order_id                 BIGINT       NOT NULL AUTO_INCREMENT,
    member_id                BIGINT,
    performance_id           BIGINT,
    payment_key              VARCHAR(255),
    ticket_date_id           BIGINT,
    enable_date              DATETIME,
    ticket_order_status      VARCHAR(20),
    paid_at                  DATETIME,
    cancel_at                DATETIME,
    paid_amount              BIGINT,
    cancel_amount            BIGINT       NOT NULL DEFAULT 0,
    applied_discount_type    VARCHAR(30),
    applied_discount_value   VARCHAR(255),
    create_date              DATETIME,
    update_date              DATETIME,
    PRIMARY KEY (order_id),
    CONSTRAINT fk_orders_member      FOREIGN KEY (member_id)      REFERENCES member (id),
    CONSTRAINT fk_orders_performance FOREIGN KEY (performance_id) REFERENCES performance (id),
    CONSTRAINT fk_orders_ticket_date FOREIGN KEY (ticket_date_id) REFERENCES ticket_date (id)
);

CREATE TABLE ticket_pur_chase_log (
    id             BIGINT      NOT NULL AUTO_INCREMENT,
    order_order_id BIGINT,
    ticket_type    VARCHAR(30),
    count          BIGINT,
    unit_price     BIGINT,
    PRIMARY KEY (id),
    CONSTRAINT fk_tpcl_order FOREIGN KEY (order_order_id) REFERENCES orders (order_id)
);

CREATE TABLE order_member_snapshot (
    id       BIGINT NOT NULL AUTO_INCREMENT,
    order_id BIGINT NOT NULL,
    age      BIGINT,
    gender   VARCHAR(20),
    area     VARCHAR(50),
    genres   JSON,
    PRIMARY KEY (id),
    UNIQUE KEY uq_oms_order_id (order_id),
    CONSTRAINT fk_oms_order FOREIGN KEY (order_id) REFERENCES orders (order_id)
);

CREATE TABLE inquiry (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    member_id      BIGINT       NOT NULL,
    title          VARCHAR(255) NOT NULL,
    description    TEXT         NOT NULL,
    inquiry_status VARCHAR(20)  NOT NULL,
    inquiry_type   VARCHAR(30)  NOT NULL,
    inquiry_ref_id BIGINT,
    create_date    DATETIME,
    update_date    DATETIME,
    PRIMARY KEY (id),
    CONSTRAINT fk_inquiry_member FOREIGN KEY (member_id) REFERENCES member (id)
);

CREATE TABLE notice (
    id          BIGINT NOT NULL AUTO_INCREMENT,
    type        VARCHAR(50)  NOT NULL,
    content     TEXT         NOT NULL,
    create_date DATETIME,
    update_date DATETIME,
    PRIMARY KEY (id)
);

CREATE TABLE s3_file (
    id         BIGINT       NOT NULL AUTO_INCREMENT,
    ref_type   VARCHAR(50),
    `key`      VARCHAR(255),
    is_updated TINYINT(1)   NOT NULL DEFAULT 0,
    deleted    TINYINT(1)   NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uq_s3_file_key (`key`)
);

CREATE TABLE search_keyword (
    id           BIGINT       NOT NULL AUTO_INCREMENT,
    keyword_type VARCHAR(30),
    keyword      VARCHAR(255),
    deleted      TINYINT(1)   NOT NULL DEFAULT 0,
    PRIMARY KEY (id)
);

CREATE TABLE user_log (
    id          BIGINT      NOT NULL AUTO_INCREMENT,
    age         BIGINT,
    gender      VARCHAR(20),
    area        VARCHAR(50),
    genres      JSON,
    device_type VARCHAR(20),
    ref_type    VARCHAR(50),
    ref_id      BIGINT,
    act_at      DATETIME,
    action_type VARCHAR(50),
    meta_data   JSON,
    PRIMARY KEY (id)
);

-- ── 오픈런 pending 변경 테이블 (016 + 017 최종) ──────────────────────────

CREATE TABLE ticket_info_change (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    performance_id BIGINT       NOT NULL,
    ticket_type    VARCHAR(30),
    price          BIGINT,
    effective_from DATETIME     NOT NULL,
    applied        TINYINT(1)   NOT NULL DEFAULT 0,
    deleted        TINYINT(1)   NOT NULL DEFAULT 0,
    create_date    DATETIME,
    update_date    DATETIME,
    PRIMARY KEY (id),
    CONSTRAINT fk_tic_performance FOREIGN KEY (performance_id) REFERENCES performance (id)
);

CREATE TABLE discount_change (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    performance_id BIGINT       NOT NULL,
    discount_type  VARCHAR(30),
    discount_value VARCHAR(255),
    effective_from DATETIME     NOT NULL,
    applied        TINYINT(1)   NOT NULL DEFAULT 0,
    deleted        TINYINT(1)   NOT NULL DEFAULT 0,
    create_date    DATETIME,
    update_date    DATETIME,
    PRIMARY KEY (id),
    CONSTRAINT fk_dc_performance FOREIGN KEY (performance_id) REFERENCES performance (id)
);

CREATE TABLE amount_change (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    performance_id BIGINT       NOT NULL,
    amount         BIGINT       NOT NULL,
    effective_from DATETIME     NOT NULL,
    applied        TINYINT(1)   NOT NULL DEFAULT 0,
    deleted        TINYINT(1)   NOT NULL DEFAULT 0,
    create_date    DATETIME,
    update_date    DATETIME,
    PRIMARY KEY (id),
    CONSTRAINT fk_ac_performance FOREIGN KEY (performance_id) REFERENCES performance (id)
);

CREATE TABLE open_run_schedule_change (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    performance_id BIGINT       NOT NULL,
    day_mask       INT          NOT NULL,
    start_time     TIME         NOT NULL,
    effective_from DATETIME     NOT NULL,
    applied        TINYINT(1)   NOT NULL DEFAULT 0,
    deleted        TINYINT(1)   NOT NULL DEFAULT 0,
    create_date    DATETIME,
    update_date    DATETIME,
    PRIMARY KEY (id),
    CONSTRAINT fk_orsc_performance FOREIGN KEY (performance_id) REFERENCES performance (id)
);

-- ── FCM 푸시 토큰 (020) ──────────────────────────────────────────────────

CREATE TABLE fcm_token (
    id          BIGINT       NOT NULL AUTO_INCREMENT,
    member_id   BIGINT       NOT NULL,
    token       VARCHAR(255) NOT NULL,
    deleted     TINYINT(1)   NOT NULL DEFAULT 0,
    create_date DATETIME,
    update_date DATETIME,
    PRIMARY KEY (id),
    CONSTRAINT fk_fcm_token_member FOREIGN KEY (member_id) REFERENCES member (id)
);

-- ── 공연 즐겨찾기 (021) ──────────────────────────────────────────────────

CREATE TABLE favorite (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    member_id      BIGINT       NOT NULL,
    performance_id BIGINT       NOT NULL,
    deleted        TINYINT(1)   NOT NULL DEFAULT 0,
    create_date    DATETIME,
    update_date    DATETIME,
    PRIMARY KEY (id),
    UNIQUE KEY uq_favorite_member_performance (member_id, performance_id),
    CONSTRAINT fk_favorite_member      FOREIGN KEY (member_id)      REFERENCES member (id),
    CONSTRAINT fk_favorite_performance FOREIGN KEY (performance_id) REFERENCES performance (id)
);

-- ── RabbitMQ DLQ 실패 이벤트 기록 (023) ───────────────────────────────────

CREATE TABLE failed_event (
    id             BIGINT       NOT NULL AUTO_INCREMENT,
    event_type     VARCHAR(50)  NOT NULL,
    target         VARCHAR(255),
    description    VARCHAR(500),
    origin_queue   VARCHAR(100) NOT NULL,
    failure_reason TEXT,
    payload        TEXT,
    occurred_at    DATETIME     NOT NULL,
    create_date    DATETIME,
    update_date    DATETIME,
    PRIMARY KEY (id)
);
