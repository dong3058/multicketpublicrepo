package com.yeogong.demo.kopisrest.entity;

import com.yeogong.demo.util.jwt.BaseTime;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;

/**
 * 추출 단계(파티션 Worker/집계 Step)와 실제 KOPIS 전송 단계(순차 Tasklet)를 분리하기 위한 스테이징
 * 테이블 — "복구 가능성"의 핵심이다. 추출이 끝난 뒤 전송 전에 배치가 죽어도, 재시작 시
 * {@link KopisOutboundItemStatus#PENDING}인 행만 이어서 전송하면 되고 추출을 다시 하지 않는다.
 *
 * <p>{@link #sortKey}는 KOPIS {@code fromCnt}/{@code toCnt} 분할전송 순서를 결정하는 정렬 기준이다
 * — {@code TICKET_LIST}는 {@code Order.orderId}, {@code DAILY_SUM}/{@code MONTHLY_SUM}은 집계 생성
 * 시 매긴 순번이다(둘 다 각 추출 단계에서 겹치지 않는 범위로 나뉘어 채워지므로, 병렬로 채워져도
 * sortKey 기준 정렬은 전역적으로 일관된다).</p>
 *
 * <p>{@link #payload}는 이미 완성된 {@code items[]} 원소 1건의 JSON 직렬화 문자열이다 — jsonb 대신
 * TEXT를 쓰는 이유는 {@link com.yeogong.demo.performance.Performance#getDetailImageUrls()} 쪽
 * 주석에 남아있는 Hibernate 6.6.8 jsonb 바인딩 이슈를 피하기 위함이다.</p>
 */
@Entity
@Getter
@NoArgsConstructor
@Table(name = "kopis_outbound_item")
public class KopisOutboundItem extends BaseTime {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private KopisOutboundGubun gubun;

    @Column(name = "target_date", nullable = false)
    private LocalDate targetDate;

    @Column(name = "sort_key", nullable = false)
    private Long sortKey;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String payload;

    /**
     * TICKET_LIST 행에만 채워진다(DAILY_SUM/MONTHLY_SUM은 티켓 단위 개념이 없어 null) —
     * {@link #eventType}과 함께 {@code (gubun, target_date, ticket_innb, event_type)} 유니크
     * 제약의 대상이다.
     */
    @Column(name = "ticket_innb")
    private String ticketInnb;

    /** "1"(예매) 또는 "2"(취소) — {@link #ticketInnb}와 마찬가지로 TICKET_LIST 행에만 채워진다. */
    @Column(name = "event_type")
    private String eventType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private KopisOutboundItemStatus status;

    @Builder
    public KopisOutboundItem(KopisOutboundGubun gubun, LocalDate targetDate, Long sortKey, String ticketInnb,
                              String eventType, String payload) {
        this.gubun = gubun;
        this.targetDate = targetDate;
        this.sortKey = sortKey;
        this.ticketInnb = ticketInnb;
        this.eventType = eventType;
        this.payload = payload;
        this.status = KopisOutboundItemStatus.PENDING;
    }

    public void markSent() {
        this.status = KopisOutboundItemStatus.SENT;
    }
}
