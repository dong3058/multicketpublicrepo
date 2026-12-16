-- liquibase formatted sql

-- changeset yeogong:106-seed-kopis-send-test-data context:kopis-test dbms:postgresql splitStatements:false
-- comment: KOPIS 데이터 송신(kopisrest) 연동 테스트용 데이터. kopis-test context에서만 실행된다
--          (spring.liquibase.contexts 기본값은 default라 운영/일반 기동에서는 실행되지 않는다 —
--          application-dev.yaml의 LIQUIBASE_CONTEXTS 참고). KopisrestTestController의 수동 실행 경로가
--          이 데이터를 그대로 추출·전송한다(KOPIS 전송 on, kopis_id 없음).
--          - 회원 2명(남/여, 출생연도 다름 — sexdstn/age 확인용), 공연 1개(전송 on, 극작가/수상실적 입력),
--            회차는 2026-10-01 ~ 2026-12-31 매일 19:00.
--          - 주문: 2026-10-01 ~ 2026-10-31(월별 monthlysumList 확인용), 2026-11-09 ~ 2026-11-30
--            (일별 ticketList/dailysumList 확인용) 매일 4건. 2건은 결제완료(SUCCESS), 2건은 결제 후
--            취소(CANCEL)로 성공:취소 = 1:1. 취소는 다음날 11시(구간 마지막 날이면 같은 날 22시)라
--            예매가 항상 취소보다 먼저 전송된다.
--          - 주문당 1~3매, 5건마다 10% 할인, 결제수단(카드/계좌이체/간편결제)과 예매 경로(WEB/MOBILE)를
--            번갈아 넣는다. 전화번호 컬럼은 암호화 컬럼이라(PhoneNumberConverter) 비워 둔다.
--          식별자: 회원 이메일 kopis-test-*@multicket.test, 공연 제목 '[KOPIS 테스트]'로 시작,
--          주문 payment_key 'kopis-test-'로 시작. 지우는 방법은 맨 아래 rollback 참고.
DO $$
DECLARE
    v_member_ids   BIGINT[];
    v_perf_id      BIGINT;
    v_day          DATE;
    v_seq          INTEGER := 0;
    v_i            INTEGER;
    v_member_id    BIGINT;
    v_ticket_date  RECORD;
    v_paid_at      TIMESTAMP;
    v_cancel_at    TIMESTAMP;
    v_window_end   DATE;
    v_is_cancel    BOOLEAN;
    v_count        BIGINT;
    v_unit_price   BIGINT := 30000;
    v_list_price   BIGINT;
    v_discount     BIGINT;
    v_paid         BIGINT;
    v_order_id     BIGINT;
    v_method       TEXT;
BEGIN
    INSERT INTO member (email, nick_name, name, gender, year, month, day, login_type, member_type,
                        member_status, email_white_list, create_date, update_date)
    VALUES ('kopis-test-1@multicket.test', 'KOPIS테스트1', 'KOPIS테스트1', 'MALE',   1990, 3, 15, 'LOCAL', 'AUDIENCE',
            'COMPLETE', 'NONE', now(), now()),
           ('kopis-test-2@multicket.test', 'KOPIS테스트2', 'KOPIS테스트2', 'FEMALE', 1998, 7, 2,  'LOCAL', 'AUDIENCE',
            'COMPLETE', 'NONE', now(), now());
    SELECT array_agg(id ORDER BY id) INTO v_member_ids
    FROM member WHERE email LIKE 'kopis-test-%@multicket.test';

    INSERT INTO performance (title, venue_name, start_date, end_date, ticket_open_date, run_time, age_limit,
                             synopsis, area, region, is_open_run, price, member_id, deleted, organizer,
                             ticket_amount, max_reservation_per_person, ticket_links,
                             kopis_send_enabled, prf_originator, single_sale, awards, create_date, update_date)
    VALUES ('[KOPIS 테스트] 연동 확인용 뮤지컬', '테스트 아트홀', '2026-10-01 19:00', '2026-12-31 19:00',
            '2026-09-01 10:00', '100분', 12, 'KOPIS 송신 연동 테스트용 공연입니다.', 'SEOUL', 'SEOUL', FALSE,
            v_unit_price, v_member_ids[1], FALSE, '(주)멀티켓테스트', 100000, 10, '{}'::TEXT[],
            TRUE, '테스트 작가', TRUE, '제1회 테스트 어워즈 작품상', now(), now())
    RETURNING id INTO v_perf_id;

    INSERT INTO genre_association (genre_id, performance_id)
    SELECT g.id, v_perf_id FROM genre g WHERE g.genre_type = 'MUSICAL';

    INSERT INTO ticket_date (performance_id, enable_date, amount_left, deleted)
    SELECT v_perf_id, d + TIME '19:00', 1000, FALSE
    FROM generate_series(DATE '2026-10-01', DATE '2026-12-31', INTERVAL '1 day') AS d;

    FOR v_day IN
        SELECT d::DATE FROM generate_series(DATE '2026-10-01', DATE '2026-10-31', INTERVAL '1 day') AS d
        UNION ALL
        SELECT d::DATE FROM generate_series(DATE '2026-11-09', DATE '2026-11-30', INTERVAL '1 day') AS d
        ORDER BY 1
    LOOP
        v_window_end := CASE WHEN v_day <= DATE '2026-10-31' THEN DATE '2026-10-31' ELSE DATE '2026-11-30' END;

        -- 관람 회차: 결제일 7일 뒤(회차 범위를 넘으면 마지막 회차)
        SELECT id, enable_date INTO v_ticket_date
        FROM ticket_date
        WHERE performance_id = v_perf_id AND enable_date <= LEAST(v_day + 7, DATE '2026-12-31') + TIME '19:00'
        ORDER BY enable_date DESC LIMIT 1;

        FOR v_i IN 0..3 LOOP
            v_seq       := v_seq + 1;
            v_member_id := v_member_ids[1 + (v_seq % 2)];
            v_is_cancel := (v_i % 2 = 1);
            v_paid_at   := v_day + make_interval(hours => 10 + v_i * 3, mins => (v_seq * 7) % 60);
            v_cancel_at := CASE
                               WHEN NOT v_is_cancel THEN NULL
                               WHEN v_day < v_window_end THEN (v_day + 1) + TIME '11:00'
                               ELSE v_day + TIME '22:00'
                           END;
            v_count      := 1 + (v_seq % 3);
            v_list_price := v_unit_price * v_count;
            v_discount   := CASE WHEN v_seq % 5 = 0 THEN v_list_price / 10 ELSE 0 END;
            v_paid       := v_list_price - v_discount;
            v_method     := CASE v_seq % 3 WHEN 0 THEN '카드' WHEN 1 THEN '계좌이체' ELSE '간편결제(카카오페이)' END;

            INSERT INTO orders (member_id, payment_key, payment_method, performance_id, ticket_date_id, enable_date,
                                ticket_order_status, paid_at, cancel_at,
                                -- 전액 취소는 결제액이 cancel_amount로 옮겨간다(Order#applyCancellation과 같은 모양)
                                paid_amount, cancel_amount, discount_amount,
                                applied_discount_type, applied_discount_value, applied_discount_name,
                                buyer_name, buyer_email, buyer_birth_date, reservation_channel,
                                ticket_received, create_date, update_date)
            VALUES (v_member_id, 'kopis-test-' || v_seq, v_method, v_perf_id, v_ticket_date.id, v_ticket_date.enable_date,
                    CASE WHEN v_is_cancel THEN 'CANCEL' ELSE 'SUCCESS' END, v_paid_at, v_cancel_at,
                    CASE WHEN v_is_cancel THEN 0 ELSE v_paid END, CASE WHEN v_is_cancel THEN v_paid ELSE 0 END, v_discount,
                    CASE WHEN v_discount > 0 THEN 'PERCENT' END, CASE WHEN v_discount > 0 THEN '10' END,
                    CASE WHEN v_discount > 0 THEN '테스트 10% 할인' END,
                    'KOPIS테스트' || (1 + (v_seq % 2)), 'kopis-test-' || (1 + (v_seq % 2)) || '@multicket.test',
                    DATE '1990-03-15', CASE WHEN v_seq % 2 = 0 THEN 'WEB' ELSE 'MOBILE' END,
                    FALSE, v_paid_at - INTERVAL '1 minute', COALESCE(v_cancel_at, v_paid_at))
            RETURNING order_id INTO v_order_id;

            -- 취소 주문은 재고 복원으로 count가 0이 되고 original_count만 원래 매수를 유지한다
            INSERT INTO ticket_pur_chase_log (order_order_id, ticket_type, unit_price, count, original_count)
            VALUES (v_order_id, 'NORMAL', v_unit_price, CASE WHEN v_is_cancel THEN 0 ELSE v_count END, v_count);
        END LOOP;
    END LOOP;
END $$;

-- rollback DELETE FROM kopis_outbound_item WHERE sort_key IN (SELECT order_id FROM orders WHERE payment_key LIKE 'kopis-test-%') AND gubun = 'TICKET_LIST';
-- rollback DELETE FROM ticket_pur_chase_log WHERE order_order_id IN (SELECT order_id FROM orders WHERE payment_key LIKE 'kopis-test-%');
-- rollback DELETE FROM orders WHERE payment_key LIKE 'kopis-test-%';
-- rollback DELETE FROM ticket_date WHERE performance_id IN (SELECT id FROM performance WHERE title LIKE '[KOPIS 테스트]%');
-- rollback DELETE FROM genre_association WHERE performance_id IN (SELECT id FROM performance WHERE title LIKE '[KOPIS 테스트]%');
-- rollback DELETE FROM performance WHERE title LIKE '[KOPIS 테스트]%';
-- rollback DELETE FROM member WHERE email LIKE 'kopis-test-%@multicket.test';
