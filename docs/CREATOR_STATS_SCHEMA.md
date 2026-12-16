# 크리에이터 통계용 테이블 관계 (의도적 비정규화)

> 파일 위치: `docs/CREATOR_STATS_SCHEMA.md`
> 설계 배경(왜 조인을 줄였는지, 정합성 리스크가 왜 낮은지)은 문서가 아니라 `Order.performance`/
> `Order.enableDate`/`TicketPurChaseLog`의 필드·클래스 주석 참고.

크리에이터 대시보드(`CreatorService.getDashboard`, `getReservationSummary`, `exportReservationsCsv`)는
공연별 예매 추이·회차별 예매율·매출 집계를 매 요청마다 실시간 집계 쿼리로 계산한다
(`OrderAdvanceRepositoryImpl`). 이 조회 경로의 조인 단계를 줄이기 위해 `Order`/`TicketPurChaseLog`는
정규화 원칙(하나의 사실은 한 곳에만 저장)을 일부 포기하고 있다.

---

## 1. Order — Performance/TicketDate 이중 참조 + enableDate 스냅샷

```
정규화된 형태(참조용, 실제로는 사용하지 않음)          실제 구현(비정규화)

  Performance                                        Performance
      ▲                                                  ▲       ▲
      │ performance_id                                   │       │ performance_id (중복 저장)
      │                                                   │       │
  TicketDate                                          TicketDate  │
      ▲                                                  ▲        │
      │ ticket_date_id                                   │        │
      │                                                   │        │
    Order  ──── performance 조회 시 TicketDate 경유 ──▶  Order ───┘
                                                       (ticket_date_id, performance_id, enableDate 모두 보유)
```

```java
// Order.java
@ManyToOne @JoinColumn(name = "ticket_date_id")
private TicketDate ticketDate;      // FK, 삭제 시 null로 해제될 수 있음
private LocalDateTime enableDate;   // ← ticketDate.enableDate 스냅샷(구매 시점 값 고정)

@ManyToOne
private Performance performance;    // ← TicketDate를 거치지 않고 바로 조회하기 위한 중복 FK
```

`OrderAdvanceRepositoryImpl`은 `order.performance.id.eq(performanceId)`(공연 직접 필터)와
`order.ticketDate`/`order.enableDate`(회차 정보가 필요할 때만)를 이 파일의 거의 모든 집계 메서드에서
독립적으로 사용한다 — 구체적인 쿼리별 사용처는
[`CREATOR_STATS_QUERY_FLOW.md`](./CREATOR_STATS_QUERY_FLOW.md) 참고.

---

## 2. TicketPurChaseLog — TicketInfo를 참조하지 않고 가격을 스냅샷으로 저장

```
정규화된 형태(참조용)                              실제 구현(비정규화 — 스냅샷)

  TicketInfo (ticketType, price)                  TicketInfo (ticketType, price)
       ▲                                                    ↑
       │ ticket_info_id (FK 없음)                            └─ 구매 시점에 값만 복사
       │
  TicketPurChaseLog ──ticket_info_id──▶ TicketInfo    TicketPurChaseLog (unitPrice, ticketType 자체 컬럼)
       │                                                    │
       ▼                                                    ▼
     Order                                                Order
```

```java
// TicketPurChaseLog.java — TicketInfo FK가 없다
private Long unitPrice;     // 구매 당시 가격 스냅샷
private TicketType ticketType;
```

---

## 3. 종합 그림

```
                         ┌─────────────┐
                         │ Performance │
                         └──────┬──────┘
                    performance_id (중복 FK)
                                │
              ┌─────────────────┼──────────────────┐
              │                 │                   │
       ┌──────▼──────┐   ┌──────▼──────┐    ┌───────▼───────┐
       │ TicketDate  │   │  TicketInfo │    │     Order      │
       │ (회차/재고) │   │ (타입/가격) │    │ performance ───┼─▶ (위 화살표, 중복 FK)
       └──────┬──────┘   └─────────────┘    │ ticketDate ────┼─▶ TicketDate
              │                              │ member         │
              │            FK 없음 (스냅샷)   └───────┬────────┘
              │                 ▲                    │
              │                 │            ┌───────▼────────────┐
              │                 └────────────┤ TicketPurChaseLog   │
              │                              │ unitPrice (스냅샷)  │
              │                              │ ticketType (스냅샷) │
              │                              │ count               │
              │                              └─────────────────────┘
              │
      (enableDate, amountLeft — 회차별 재고/예매율 계산용)
```

## 관련 파일 목록

| 파일 | 역할 |
|---|---|
| `payment/entity/Order.java` | `performance`/`ticketDate`/`enableDate` 중복 저장 |
| `ticket/entity/TicketPurChaseLog.java` | `unitPrice`/`ticketType` 스냅샷 |
| `payment/repository/OrderAdvanceRepositoryImpl.java` | 이 비정규화를 활용하는 실제 집계 쿼리 |
| `docs/CREATOR_STATS_QUERY_FLOW.md` | 위 쿼리들이 실제로 호출되는 흐름 |
